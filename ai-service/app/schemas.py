from datetime import date
from decimal import Decimal
from typing import Annotated, Literal, Self

from pydantic import BaseModel, ConfigDict, Field, StringConstraints, field_validator, model_validator


class HealthResponse(BaseModel):
    status: Literal["ok"]
    service: Literal["mizan-ai"]


class Contract(BaseModel):
    model_config = ConfigDict(extra="forbid", strict=True, hide_input_in_errors=True)


Language = Literal["fr", "en"]
Money = Annotated[int, Field(ge=0, le=10**15)]
Category = Annotated[str, StringConstraints(pattern=r"^[a-z][a-z0-9_]{0,39}$")]
Quality = Literal["SUFFICIENT", "LIMITED", "INSUFFICIENT"]
Source = Literal["GROQ", "GEMINI", "DETERMINISTIC_FALLBACK"]
PatternCode = Literal[
    "CASHFLOW_COMPRESSION", "REVENUE_EXPENSE_DIVERGENCE", "EXPENSE_GROWTH_PRESSURE",
    "REVENUE_VOLATILITY", "PERSISTENT_NEGATIVE_CASHFLOW", "EXPENSE_SPIKE",
    "UNUSUAL_TRANSACTION", "EXPENSE_CONCENTRATION", "DOCUMENTATION_GAP",
    "INCOMPLETE_FINANCIAL_HISTORY", "RECURRING_COST_PRESSURE",
]


class Business(Contract):
    activity_type: Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=80)]


def parse_date(value):
    if isinstance(value, str):
        parsed = date.fromisoformat(value)
        if value != parsed.isoformat():
            raise ValueError("Expected ISO date YYYY-MM-DD")
        return parsed
    return value


class Period(Contract):
    start: date
    end: date
    cadence: Literal["week", "month", "custom"] = "month"

    @field_validator("start", "end", mode="before")
    @classmethod
    def parse_iso_date(cls, value):
        return parse_date(value)

    @model_validator(mode="after")
    def check_range(self) -> Self:
        if not 1 <= self.days <= 366:
            raise ValueError("Period must have between one and 366 inclusive days")
        return self

    @property
    def days(self) -> int:
        return (self.end - self.start).days + 1


class FinancialPeriod(Contract):
    period: Period
    revenue_millimes: Money
    expenses_millimes: Money
    coverage: Literal["complete", "partial", "unknown"] = "unknown"
    # A complete ledger query does not establish that the merchant recorded all activity.
    ledger_coverage: Literal["complete"] | None = None
    expense_breakdown: Annotated[dict[Category, Money], Field(max_length=40)] = Field(default_factory=dict)
    transaction_count: int | None = Field(default=None, ge=0)
    justified_count: int | None = Field(default=None, ge=0)
    longest_recording_gap_days: int | None = Field(default=None, ge=0)

    @model_validator(mode="after")
    def check_totals(self) -> Self:
        if sum(self.expense_breakdown.values()) > self.expenses_millimes:
            raise ValueError("Expense breakdown exceeds total expenses")
        if self.justified_count is not None and (
            self.transaction_count is None or self.justified_count > self.transaction_count
        ):
            raise ValueError("Justified count requires a matching transaction count")
        if self.longest_recording_gap_days is not None and self.longest_recording_gap_days > self.period.days:
            raise ValueError("Recording gap exceeds the period")
        if self.transaction_count == 0 and (self.revenue_millimes or self.expenses_millimes):
            raise ValueError("Positive totals require recorded transactions")
        return self


class TransactionObservation(Contract):
    date: date
    direction: Literal["revenue", "expense"]
    category: Category
    amount_millimes: Money
    # Free text can be present in caller data but is excluded from serialization.
    description: str | None = Field(default=None, max_length=500, exclude=True, repr=False)


    @field_validator("date", mode="before")
    @classmethod
    def parse_iso_date(cls, value):
        return parse_date(value)


class FinancialContext(Contract):
    business: Business
    currency: Literal["TND"] = "TND"
    current: FinancialPeriod
    history: list[FinancialPeriod] = Field(default_factory=list, max_length=24)
    transactions: list[TransactionObservation] = Field(default_factory=list, max_length=2000)

    @model_validator(mode="after")
    def check_timeline(self) -> Self:
        periods = sorted(self.history, key=lambda entry: entry.period.start) + [self.current]
        if any(left.period.end >= right.period.start for left, right in zip(periods, periods[1:])):
            raise ValueError("Historical periods must precede current without overlapping")
        observations = [[] for _ in periods]
        for entry in self.transactions:
            for index, period in enumerate(periods):
                if period.period.start <= entry.date <= period.period.end:
                    observations[index].append(entry)
                    break
            else:
                raise ValueError("Transaction observations must fall within a supplied period")
        for period, entries in zip(periods, observations):
            if period.transaction_count is not None and len(entries) > period.transaction_count:
                raise ValueError("Transaction observations exceed the recorded count")
            if (sum(t.amount_millimes for t in entries if t.direction == "revenue") > period.revenue_millimes
                or sum(t.amount_millimes for t in entries if t.direction == "expense") > period.expenses_millimes):
                raise ValueError("Transaction observations exceed recorded totals")
        return self


class MonitorRequest(Contract):
    context: FinancialContext
    language: Language = "fr"
    max_insights: int = Field(default=3, ge=1, le=11)


class ConversationTurn(Contract):
    role: Literal["merchant", "advisor"]
    text: str = Field(min_length=1, max_length=500)


class ScenarioRequest(Contract):
    target: Literal["revenue", "expenses", "expense_category", "one_time_expense"]
    category: Category | None = None
    change_millimes: int | None = Field(default=None, ge=-(10**15), le=10**15)
    change_percent: Decimal | None = Field(default=None, ge=-100, le=1000, decimal_places=4, strict=False)

    @model_validator(mode="after")
    def check_change(self) -> Self:
        if (self.change_millimes is None) == (self.change_percent is None):
            raise ValueError("Supply exactly one scenario adjustment")
        if (self.target == "expense_category") != (self.category is not None):
            raise ValueError("Category is required only for category scenarios")
        if self.target == "one_time_expense" and (self.change_millimes is None or self.change_millimes <= 0):
            raise ValueError("One-time expense requires a positive amount")
        return self


FactKey = Literal['expected_receipts', 'expected_payments', 'available_cash', 'debt_balance',
                  'monthly_repayment', 'fixed_charges', 'stock_purchase', 'customer_delay_days']
Horizon = Literal['this_week', 'next_week', 'monthly', 'one_time', 'unspecified']
DialogueTopic = Literal['cashflow', 'debt', 'inventory', 'bank_balance', 'overview',
                        'expenses', 'revenue', 'documentation', 'clarify', 'general']


class ConversationFact(Contract):
    key: FactKey
    value: Money | None = None
    provenance: Literal['USER_ASSUMPTION', 'UNKNOWN'] = 'USER_ASSUMPTION'
    horizon: Horizon = 'unspecified'
    timing: Literal['monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday', 'sunday', 'unknown'] = 'unknown'
    source_text: str = Field(max_length=240)
    declared_on: date

    @field_validator('declared_on', mode='before')
    @classmethod
    def iso_date(cls, value):
        return parse_date(value)

    @model_validator(mode='after')
    def consistent_provenance(self):
        if (self.provenance == 'UNKNOWN') != (self.value is None):
            raise ValueError('Unknown declarations cannot contain a known value')
        if self.key == 'customer_delay_days' and self.value is not None and self.value > 366:
            raise ValueError('Customer delay exceeds the supported date window')
        return self


class ConversationState(Contract):
    baseline_start: date
    baseline_end: date
    facts: list[ConversationFact] = Field(default_factory=list, max_length=8)
    topic: DialogueTopic = 'general'
    focus: FactKey | Literal['revenue', 'expenses'] | None = None
    awaiting: Literal['expected_flows', 'available_cash', 'has_debt', 'repayment_schedule', 'stock_cost', 'horizon', 'clarify'] | None = None
    notes: list[Literal['supplier_advance', 'uncertain_receipts', 'declared_debt_exists']] = Field(default_factory=list, max_length=3)
    forecast_horizon: Horizon = 'unspecified'

    @field_validator('baseline_start', 'baseline_end', mode='before')
    @classmethod
    def iso_date(cls, value):
        return parse_date(value)

    @model_validator(mode='after')
    def unique_facts(self):
        if len({fact.key for fact in self.facts}) != len(self.facts):
            raise ValueError('Conversation facts must have unique keys')
        if self.baseline_end < self.baseline_start:
            raise ValueError('Invalid conversation baseline')
        return self


class AdvisorRequest(Contract):
    question: str = Field(min_length=1, max_length=1000)
    context: FinancialContext
    history: list[ConversationTurn] = Field(default_factory=list, max_length=6)
    previous_insight_id: str | None = Field(default=None, max_length=100)
    language: Language = "fr"
    scenario: ScenarioRequest | None = None
    conversation_state: ConversationState | None = None


class Evidence(Contract):
    evidence_id: str
    metric: str
    period: Period
    reference_period: Period | None = None
    reference_end_date: date | None = None
    observation_date: date | None = None
    category: Category | None = None
    value: int | Decimal
    unit: Literal["millimes", "percent", "count", "days", "ratio"]
    method: str
    sample_size: int | None = None
    reference_median_millimes: Decimal | None = None
    reference_mad_millimes: Decimal | None = None
    limitation_code: str | None = None


class Pattern(Contract):
    pattern_code: PatternCode
    severity: Literal["INFO", "ATTENTION", "WARNING"]
    evidence_refs: list[str]
    evidence_quality: Quality


class Statement(Contract):
    kind: Literal[
        "OBSERVED_FACT", "USER_ASSUMPTION", "SIMULATED_RESULT", "USER_DECLARATION",
        "POSSIBLE_HYPOTHESIS", "MISSING_INFORMATION", "RECOMMENDED_ACTION",
    ]
    text: str
    evidence_refs: list[str] = Field(default_factory=list)


class Insight(Pattern):
    insight_id: str
    title: str
    diagnosis: str
    observed_facts: list[Statement]
    evidence: list[Evidence]
    hypotheses: list[Statement]
    missing_information: list[Statement]
    clarifying_question: str | None = None
    recommended_actions: list[Statement]
    data_limitations: list[str]
    generation_source: Source


class MonitorResponse(Contract):
    summary: str
    insights: list[Insight]
    detected_patterns: list[Pattern]
    evidence: list[Evidence]
    limitations: list[str]
    clarifying_question: str | None = None
    suggested_next_action: str | None = None


class ScenarioResult(Contract):
    kind: Literal["SCENARIO"] = "SCENARIO"
    calculation_source: Literal["DETERMINISTIC"] = "DETERMINISTIC"
    adjustment: ScenarioRequest
    evidence: list[Evidence]
    assumptions: list[str]


class AdvisorResponse(Contract):
    answer: str
    user_assumptions: list[Statement] = Field(default_factory=list)
    simulated_results: list[Statement] = Field(default_factory=list)
    user_declarations: list[Statement] = Field(default_factory=list)
    interpretation_status: Literal["NOT_REQUESTED", "ACCEPTED", "FALLBACK"] = "NOT_REQUESTED"
    observed_facts: list[Statement] = Field(default_factory=list)
    used_evidence_refs: list[str] = Field(default_factory=list)
    evidence: list[Evidence] = Field(default_factory=list)
    limitations: list[str]
    hypotheses: list[Statement] = Field(default_factory=list)
    missing_information: list[Statement] = Field(default_factory=list)
    recommended_actions: list[Statement] = Field(default_factory=list)
    follow_up_question: str | None = None
    scenario: ScenarioResult | None = None
    generation_source: Source = "DETERMINISTIC_FALLBACK"
    conversation_state: ConversationState | None = None

    @model_validator(mode='after')
    def meaningful_sections(self):
        self.limitations = list(dict.fromkeys(value.strip() for value in self.limitations if value.strip()))
        for name in ('user_assumptions', 'simulated_results', 'user_declarations', 'observed_facts',
                     'hypotheses', 'missing_information', 'recommended_actions'):
            rows, seen = [], set()
            for row in getattr(self, name):
                text = row.text.strip()
                if text and text.casefold() not in seen:
                    rows.append(row.model_copy(update={'text': text}))
                    seen.add(text.casefold())
            setattr(self, name, rows)
        self.follow_up_question = self.follow_up_question.strip() if self.follow_up_question else None
        return self
