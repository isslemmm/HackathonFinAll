from collections import Counter
from datetime import date
from decimal import Decimal, ROUND_HALF_UP
from statistics import median, pstdev
from typing import Iterable

from .schemas import Evidence, FinancialContext, FinancialPeriod, Period


def quantize(value: Decimal) -> Decimal:
    return value.quantize(Decimal("0.01"), rounding=ROUND_HALF_UP)


def percent(numerator: int | Decimal, denominator: int | Decimal) -> Decimal | None:
    return quantize(Decimal(numerator) * 100 / denominator) if denominator else None


def net_flow(period: FinancialPeriod) -> int:
    return period.revenue_millimes - period.expenses_millimes


def evidence(
    period: Period,
    metric: str,
    value: int | Decimal,
    unit: str,
    method: str,
    *,
    category: str | None = None,
    reference: Period | None = None,
    suffix: str | None = None,
    **metadata,
) -> Evidence:
    parts = [str(period.start), str(period.end), metric]
    if reference is not None:
        parts.extend((str(reference.start), str(reference.end)))
    parts.extend(part for part in (category, suffix) if part is not None)
    return Evidence(
        evidence_id=":".join(parts), period=period, metric=metric, value=value,
        unit=unit, method=method, category=category, reference_period=reference, **metadata,
    )


def _full_calendar_period(period: Period) -> bool:
    if period.cadence == "month":
        import calendar

        return period.start.day == 1 and period.end == date(
            period.start.year, period.start.month,
            calendar.monthrange(period.start.year, period.start.month)[1],
        )
    return period.cadence == "custom" or period.days == 7


def recorded_period(entry: FinancialPeriod) -> bool:
    has_coverage = entry.coverage == "complete" or (
        entry.coverage == "unknown" and entry.ledger_coverage == "complete"
    )
    return has_coverage and entry.transaction_count != 0 and bool(
        entry.transaction_count or entry.revenue_millimes or entry.expenses_millimes
    )


def comparable(older: FinancialPeriod, newer: FinancialPeriod) -> bool:
    a, b = older.period, newer.period
    return (
        recorded_period(older) and recorded_period(newer)
        and a.cadence == b.cadence and _full_calendar_period(a) and _full_calendar_period(b)
        and (a.cadence == "month" or a.days == b.days)
        and (b.start - a.end).days == 1
    )


def comparable_series(context: FinancialContext) -> list[FinancialPeriod]:
    series = [context.current]
    for older in sorted(context.history, key=lambda p: p.period.start, reverse=True):
        if not comparable(older, series[-1]):
            break
        series.append(older)
    return list(reversed(series))


def compare_periods(current: FinancialPeriod, previous: FinancialPeriod) -> list[Evidence]:
    if not comparable(previous, current):
        return []
    result = []
    for metric, now, before in (
        ("revenue", current.revenue_millimes, previous.revenue_millimes),
        ("expenses", current.expenses_millimes, previous.expenses_millimes),
        ("net_flow", net_flow(current), net_flow(previous)),
    ):
        change = now - before
        result.append(evidence(current.period, metric + "_change", change, "millimes",
                               "current_minus_previous", reference=previous.period))
        if before > 0:
            result.append(evidence(current.period, metric + "_change_pct", percent(change, before),
                                   "percent", "change_over_positive_previous", reference=previous.period))
    return result


def analyze_cashflow(series: list[FinancialPeriod]) -> list[Evidence]:
    current = series[-1]
    result = []
    for entry in series:
        result.extend([
            evidence(entry.period, "revenue", entry.revenue_millimes, "millimes", "recorded_total"),
            evidence(entry.period, "expenses", entry.expenses_millimes, "millimes", "recorded_total"),
            evidence(entry.period, "net_flow", net_flow(entry), "millimes", "revenue_minus_expenses"),
        ])
    expense_ratio = percent(current.expenses_millimes, current.revenue_millimes)
    if expense_ratio is not None:
        result.append(evidence(current.period, "expense_to_revenue_pct", expense_ratio,
                               "percent", "expenses_over_positive_revenue"))
    if len(series) > 1:
        result.extend(compare_periods(current, series[-2]))
    if recorded_period(current):
        streak = 0
        for entry in reversed(series):
            if net_flow(entry) >= 0:
                break
            streak += 1
        result.append(evidence(current.period, "negative_flow_streak", streak, "count",
                               "consecutive_comparable_negative_periods",
                               reference=series[-streak].period if streak else None))
    return result


def analyze_revenue_dynamics(series: list[FinancialPeriod]) -> list[Evidence]:
    current = series[-1]
    result = [
        evidence(current.period, "comparable_period_count",
                 len(series) if recorded_period(current) else 0, "count",
                 "consecutive_comparable_observed_periods"),
    ]
    if len(series) < 3:
        return result
    reference = series[0].period
    revenues = [entry.revenue_millimes for entry in series]
    flows = [net_flow(entry) for entry in series]
    mean = Decimal(sum(revenues)) / len(revenues)
    if mean > 0:
        revenue_cv = percent(pstdev(map(Decimal, revenues)), mean)
        result.append(evidence(current.period, "revenue_variability_pct", revenue_cv, "percent",
                               "population_stddev_over_mean", reference=reference, sample_size=len(series)))
    result.append(evidence(current.period, "net_flow_stddev", quantize(pstdev(map(Decimal, flows))),
                           "millimes", "population_stddev", reference=reference, sample_size=len(series)))
    declines = 0
    for earlier, later in reversed(list(zip(revenues, revenues[1:]))):
        if later >= earlier:
            break
        declines += 1
    result.append(evidence(current.period, "revenue_decline_streak", declines, "count",
                           "consecutive_period_over_period_declines", reference=reference,
                           sample_size=len(series)))
    return result


def analyze_expense_drivers(series: list[FinancialPeriod]) -> list[Evidence]:
    current = series[-1]
    breakdown = current.expense_breakdown
    result = []
    for category, amount in sorted(breakdown.items()):
        result.append(evidence(current.period, "category_expenses", amount, "millimes",
                               "recorded_category_total", category=category))
        share = percent(amount, current.expenses_millimes)
        if share is not None:
            result.append(evidence(current.period, "expense_share_pct", share, "percent",
                                   "category_over_total_expenses", category=category))
        count = sum(entry.expense_breakdown.get(category, 0) > 0 for entry in series)
        if len(series) >= 3 and amount > 0:
            result.append(evidence(current.period, "category_recurrence", count, "count",
                                   "periods_with_positive_category_amount", category=category,
                                   reference=series[0].period, sample_size=len(series)))
    if len(series) < 2:
        return result
    previous = series[-2]
    before = previous.expense_breakdown
    total_change = current.expenses_millimes - previous.expenses_millimes
    # Only treat an omitted category as zero when the entire breakdown reconciles.
    complete_now = sum(breakdown.values()) == current.expenses_millimes
    complete_before = sum(before.values()) == previous.expenses_millimes
    for category in sorted(breakdown.keys() | before.keys()):
        if (category not in breakdown and not complete_now) or (category not in before and not complete_before):
            continue
        change = breakdown.get(category, 0) - before.get(category, 0)
        result.append(evidence(current.period, "category_expense_change", change, "millimes",
                               "current_minus_previous_category_total", category=category,
                               reference=previous.period))
        if total_change > 0:
            result.append(evidence(current.period, "expense_increase_contribution_pct",
                                   percent(change, total_change), "percent",
                                   "category_change_over_total_expense_increase",
                                   category=category, reference=previous.period))
    if not (complete_now and complete_before):
        residual = total_change - sum(item.value for item in result if item.metric == "category_expense_change")
        result.append(evidence(current.period, "unallocated_expense_change", residual, "millimes",
                               "total_change_minus_comparable_category_changes", reference=previous.period))
    return result


def assess_data_quality(context: FinancialContext) -> list[Evidence]:
    current = context.current
    period = current.period
    result = [evidence(period, "uncategorized_expenses",
                       current.expenses_millimes - sum(current.expense_breakdown.values()),
                       "millimes", "total_minus_listed_categories")]
    if current.transaction_count is not None:
        result.append(evidence(period, "transaction_count", current.transaction_count,
                               "count", "recorded_count"))
    if current.justified_count is not None:
        result.append(evidence(period, "documented_count", current.justified_count, "count", "recorded_count"))
        share = percent(current.justified_count, current.transaction_count)
        if share is not None:
            result.append(evidence(period, "documented_share_pct", share, "percent",
                                   "supporting_documents_over_recorded_count"))
    if current.longest_recording_gap_days is not None:
        result.append(evidence(period, "longest_recording_gap", current.longest_recording_gap_days,
                               "days", "provided_recording_gap"))
    observations = [t for t in context.transactions if period.start <= t.date <= period.end]
    counts = Counter((t.date, t.direction, t.category, t.amount_millimes) for t in observations)
    duplicate_groups = sum(count > 1 for count in counts.values())
    if duplicate_groups:
        result.append(evidence(period, "possible_duplicate_groups", duplicate_groups, "count",
                               "same_date_direction_category_and_amount", sample_size=len(observations),
                               limitation_code="MATCHES_MAY_BE_LEGITIMATE"))
    dates = sorted({t.date for t in observations})
    observations_reconcile = (
        current.transaction_count == len(observations)
        and sum(t.amount_millimes for t in observations if t.direction == "revenue") == current.revenue_millimes
        and sum(t.amount_millimes for t in observations if t.direction == "expense") == current.expenses_millimes
    )
    if observations_reconcile:
        result.append(evidence(period, "days_without_records", period.days - len(dates), "days", "dates_without_entries"))
        if current.longest_recording_gap_days is None:
            interior = [(after - before).days - 1 for before, after in zip(dates, dates[1:])]
            gaps = [*interior, (dates[0] - period.start).days, (period.end - dates[-1]).days] if dates else [period.days]
            result.append(evidence(period, "longest_recording_gap", max(gaps), "days", "longest_run_without_entries"))
    return result


def current_evidence(items: Iterable[Evidence], current: FinancialPeriod, *metrics: str) -> list[Evidence]:
    return [item for item in items if item.period == current.period and item.metric in metrics]


def distribution(values: list[int]) -> tuple[Decimal, Decimal]:
    sample = list(map(Decimal, values))
    center = median(sample)
    return center, median([abs(value - center) for value in sample])
