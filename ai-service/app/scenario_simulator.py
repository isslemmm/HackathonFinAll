from decimal import Decimal, ROUND_HALF_UP

from .financial_analytics import evidence, net_flow, recorded_period
from .schemas import FinancialPeriod, Language, ScenarioRequest, ScenarioResult


class ScenarioUnavailable(ValueError):
    """The supplied period cannot support this scenario."""


def simulate_scenario(
    current: FinancialPeriod, scenario: ScenarioRequest, language: Language = "fr",
) -> ScenarioResult:
    if not recorded_period(current):
        raise ScenarioUnavailable("coverage")
    revenue, expenses = current.revenue_millimes, current.expenses_millimes
    if scenario.target == "expense_category":
        if scenario.category not in current.expense_breakdown:
            raise ScenarioUnavailable("category")
        baseline = current.expense_breakdown[scenario.category]
    else:
        baseline = {"revenue": revenue, "expenses": expenses}.get(scenario.target, 0)
    if scenario.change_percent is not None:
        if baseline == 0:
            raise ScenarioUnavailable("baseline")
        delta = int((Decimal(baseline) * scenario.change_percent / 100).quantize(Decimal(1), rounding=ROUND_HALF_UP))
    else:
        delta = scenario.change_millimes
    if baseline + delta < 0:
        raise ScenarioUnavailable("negative")
    if scenario.target == "revenue":
        revenue += delta
    else:
        expenses += delta
    simulated_net = revenue - expenses
    rows = [
        ("scenario_baseline", baseline), ("scenario_adjustment", delta),
        ("scenario_revenue", revenue), ("scenario_expenses", expenses),
        ("scenario_net_flow", simulated_net), ("scenario_net_flow_change", simulated_net - net_flow(current)),
    ]
    if scenario.change_percent is not None:
        rows.append(("scenario_adjustment_pct", scenario.change_percent))
    assumptions = [
        "Les autres montants saisis restent constants. Les changements proportionnels sont arrondis au millime le plus proche.",
        "Ce scénario porte sur la période de référence. Il ne prédit ni les résultats futurs ni les liquidités disponibles.",
    ] if language == "fr" else [
        "All other recorded amounts stay constant. Proportional changes are rounded to the nearest millime.",
        "This scenario uses the reference period. It does not predict future results or available cash.",
    ]
    return ScenarioResult(adjustment=scenario, assumptions=assumptions, evidence=[
        evidence(current.period, metric, value, "percent" if metric.endswith("_pct") else "millimes",
                 "scenario_fixed_other_inputs_round_half_up",
                 category=scenario.category if metric in ("scenario_baseline", "scenario_adjustment", "scenario_adjustment_pct") else None)
        for metric, value in rows
    ])
