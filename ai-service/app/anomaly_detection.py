from collections import defaultdict
from datetime import date
from decimal import Decimal

from .financial_analytics import distribution, evidence
from .schemas import Evidence, FinancialContext, FinancialPeriod, Period


def detect_anomalies(
    context: FinancialContext,
    series: list[FinancialPeriod],
    min_periods: int,
    min_transactions: int,
    mad_cutoff: Decimal,
    relative_cutoff: Decimal,
) -> list[Evidence]:
    current = context.current
    previous = series[:-1]
    anomalies = []

    def find(
        metric: str, value: int, sample: list[int], reference: Period, *,
        category: str | None = None, suffix: str | None = None, two_sided: bool = False,
        observation_date: date | None = None,
    ) -> None:
        center, mad = distribution(sample)
        deviation = abs(value - center) if two_sided else value - center
        if deviation <= 0:
            return
        if mad:
            unusual = Decimal("0.67448975") * deviation / mad >= mad_cutoff
            method = "modified_z_median_mad"
        else:
            # An all-zero historical median cannot support a relative deviation.
            unusual = center > 0 and deviation / center >= relative_cutoff
            method = "relative_deviation_zero_mad"
        if unusual:
            anomalies.append(evidence(
                current.period, metric, value, "millimes", method, category=category,
                reference=reference, suffix=suffix, sample_size=len(sample),
                reference_end_date=previous[-1].period.end, observation_date=observation_date,
                reference_median_millimes=center, reference_mad_millimes=mad,
                limitation_code="DESCRIPTIVE_OUTLIER_ONLY",
            ))

    if len(previous) >= min_periods:
        find("expense_period_outlier", current.expenses_millimes,
             [entry.expenses_millimes for entry in previous], previous[0].period)
        find("revenue_period_outlier", current.revenue_millimes,
             [entry.revenue_millimes for entry in previous], previous[0].period, two_sided=True)
    if not previous:
        return anomalies
    historical = defaultdict(list)
    current_observations = []
    for entry in context.transactions:
        key = (entry.direction, entry.category)
        if previous[0].period.start <= entry.date <= previous[-1].period.end:
            historical[key].append(entry.amount_millimes)
        if current.period.start <= entry.date <= current.period.end:
            current_observations.append(entry)
    eligible_count = 0
    for index, entry in enumerate(sorted(current_observations, key=lambda t: (t.date, t.direction, t.category, t.amount_millimes))):
        sample = historical[(entry.direction, entry.category)]
        if len(sample) >= min_transactions and any(sample):
            eligible_count += 1
            find("unusual_" + entry.direction + "_transaction", entry.amount_millimes, sample,
                 previous[0].period, category=entry.category, suffix=str(index), two_sided=True,
                 observation_date=entry.date)
    anomalies.append(evidence(
        current.period, "transaction_anomaly_screened_count", eligible_count, "count",
        "same_direction_and_category_reference_sample_size",
    ))
    return anomalies
