from dataclasses import dataclass
from decimal import Decimal

from pydantic import Field

from .financial_analytics import current_evidence, recorded_period
from .schemas import Contract, Evidence, FinancialPeriod, Pattern, PatternCode, Quality


class PatternThresholds(Contract):
    material_change_millimes: int = Field(default=100_000, gt=0)
    growth_gap_points: int = Field(default=10, gt=0)
    volatility_pct: int = Field(default=25, gt=0)
    expense_concentration_pct: int = Field(default=60, ge=1, le=100)
    documented_share_pct: int = Field(default=30, ge=1, le=100)
    recording_gap_days: int = Field(default=3, ge=1)
    negative_periods: int = Field(default=2, ge=2)
    recurring_periods: int = Field(default=3, ge=3)
    recurring_share_pct: int = Field(default=30, ge=1, le=100)
    anomaly_periods: int = Field(default=4, ge=4)
    anomaly_transactions: int = Field(default=8, ge=5)
    mad_cutoff: Decimal = Field(default=Decimal("3.5"), gt=0)
    relative_cutoff: Decimal = Field(default=Decimal("0.5"), gt=0)


@dataclass(frozen=True)
class RankedPattern:
    pattern: Pattern
    priority: tuple[int, int, int, bool, bool, str]


def detect_financial_patterns(
    current: FinancialPeriod, items: list[Evidence], thresholds: PatternThresholds,
) -> list[Pattern]:
    now = [item for item in items if item.period == current.period]
    by_metric = {item.metric: item for item in now if item.category is None}
    ranked: list[RankedPattern] = []
    quality: Quality = "SUFFICIENT" if recorded_period(current) else "LIMITED"

    def add(code: PatternCode, supporting: list[Evidence], *, relevance: int, magnitude: int = 0,
            persistence: int = 0, novel: bool = False, severity="ATTENTION", evidence_quality=quality):
        # Cap the magnitude band so repeated or actionable patterns can win ties.
        magnitude_band = min(3, abs(magnitude) // thresholds.material_change_millimes)
        pattern = Pattern(pattern_code=code, severity=severity,
                          evidence_refs=list(dict.fromkeys(e.evidence_id for e in supporting)),
                          evidence_quality=evidence_quality)
        ranked.append(RankedPattern(pattern, (
            relevance, magnitude_band, persistence, novel,
            evidence_quality == "SUFFICIENT", code,
        )))

    flow = by_metric.get("net_flow_change")
    expense = by_metric.get("expenses_change")
    revenue = by_metric.get("revenue_change")
    expense_pct = by_metric.get("expenses_change_pct")
    revenue_pct = by_metric.get("revenue_change_pct")
    drivers = sorted((e for e in now if e.metric == "category_expense_change" and e.value > 0),
                     key=lambda e: e.value, reverse=True)
    leading = drivers[0].category if drivers else None
    contributions = [e for e in now if leading is not None and e.category == leading
                     and e.metric == "expense_increase_contribution_pct"]
    decomposition = [*drivers[:3], *contributions,
                     *current_evidence(now, current, "unallocated_expense_change")]
    if flow and expense and revenue:
        comparison = [flow, revenue, expense, *decomposition]
        minimum = thresholds.material_change_millimes
        if flow.value <= -minimum and expense.value > 0:
            add("CASHFLOW_COMPRESSION", comparison, relevance=5,
                magnitude=abs(flow.value), severity="WARNING" if by_metric["net_flow"].value < 0 else "ATTENTION")
        if expense.value >= minimum and revenue.value < 0:
            add("REVENUE_EXPENSE_DIVERGENCE", comparison, relevance=4, magnitude=expense.value)
        if expense.value >= minimum and expense_pct and revenue_pct and (
            expense_pct.value - revenue_pct.value >= thresholds.growth_gap_points
        ):
            add("EXPENSE_GROWTH_PRESSURE", [*comparison, expense_pct, revenue_pct],
                relevance=4, magnitude=expense.value)
    streak = by_metric.get("negative_flow_streak")
    if streak and streak.value >= thresholds.negative_periods:
        add("PERSISTENT_NEGATIVE_CASHFLOW", [streak, by_metric["net_flow"]], relevance=5,
            magnitude=abs(by_metric["net_flow"].value), persistence=streak.value, severity="WARNING")
    variability = by_metric.get("revenue_variability_pct")
    revenue_outlier = by_metric.get("revenue_period_outlier")
    if revenue_outlier or (variability and variability.value >= thresholds.volatility_pct):
        supporting = [e for e in (variability, revenue_outlier, by_metric.get("revenue_decline_streak")) if e]
        add("REVENUE_VOLATILITY", supporting, relevance=3, novel=revenue_outlier is not None)
    expense_outlier = by_metric.get("expense_period_outlier")
    if expense_outlier:
        add("EXPENSE_SPIKE", [expense_outlier, *decomposition], relevance=4, novel=True,
            magnitude=int(expense_outlier.value - expense_outlier.reference_median_millimes))
    unusual = sorted((e for e in now if e.metric.startswith("unusual_")), reverse=True,
                     key=lambda e: abs(e.value - e.reference_median_millimes))
    if unusual:
        add("UNUSUAL_TRANSACTION", unusual[:5], relevance=3, novel=True,
            magnitude=int(abs(unusual[0].value - unusual[0].reference_median_millimes)),
            evidence_quality="LIMITED")
    shares = sorted((e for e in now if e.metric == "expense_share_pct"), key=lambda e: e.value, reverse=True)
    if shares and shares[0].value >= thresholds.expense_concentration_pct:
        top = shares[0]
        amounts = [e for e in now if e.metric == "category_expenses" and e.category == top.category]
        add("EXPENSE_CONCENTRATION", [top, *amounts], relevance=2,
            magnitude=amounts[0].value, severity="INFO")
    recurring = {e.category: e for e in now if e.metric == "category_recurrence"
                 and e.value >= thresholds.recurring_periods}
    for share in shares:
        if share.category in recurring and share.value >= thresholds.recurring_share_pct:
            if expense and (expense.value >= thresholds.material_change_millimes or by_metric["net_flow"].value < 0):
                count = recurring[share.category]
                add("RECURRING_COST_PRESSURE", [count, share, expense, by_metric["net_flow"]],
                    relevance=3, magnitude=abs(expense.value), persistence=count.value)
            break
    documentation = by_metric.get("documented_share_pct")
    gap = by_metric.get("longest_recording_gap")
    duplicates = by_metric.get("possible_duplicate_groups")
    unallocated = by_metric["uncategorized_expenses"]
    incomplete = [e for e in (
        documentation if documentation and documentation.value < thresholds.documented_share_pct else None,
        gap if gap and gap.value >= thresholds.recording_gap_days else None,
        duplicates, unallocated if unallocated.value > 0 else None,
    ) if e]
    if incomplete:
        add("DOCUMENTATION_GAP", incomplete, relevance=3, evidence_quality="LIMITED")
    count = by_metric["comparable_period_count"]
    if count.value < 2:
        add("INCOMPLETE_FINANCIAL_HISTORY", [count], relevance=4, evidence_quality="INSUFFICIENT")
    return [entry.pattern for entry in sorted(ranked, key=lambda entry: entry.priority, reverse=True)]
