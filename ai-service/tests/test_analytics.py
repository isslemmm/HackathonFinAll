import calendar
from decimal import Decimal

import pytest
from pydantic import ValidationError

from app.financial_patterns import PatternThresholds
from app.financial_reasoning import analyze
from app.schemas import FinancialContext


def make_period(month, revenue=8_000_000, expenses=3_800_000):
    day = calendar.monthrange(2026, month)[1]
    return {
        "period": {"start": f"2026-{month:02}-01", "end": f"2026-{month:02}-{day:02}"},
        "coverage": "complete", "revenue_millimes": revenue, "expenses_millimes": expenses,
        "expense_breakdown": {"stock_purchases": expenses // 2, "rent": expenses // 2},
        "transaction_count": 35, "justified_count": 20,
    }


def metrics(analysis, **filters):
    return [item for item in analysis.evidence if all(getattr(item, key) == val for key, val in filters.items())]


def patterns(analysis):
    return {pattern.pattern_code for pattern in analysis.patterns}


def analyze_periods(current, history=(), transactions=(), **thresholds):
    context = FinancialContext.model_validate({
        "business": {"activity_type": "grocery"}, "current": current,
        "history": list(history), "transactions": list(transactions),
    })
    return analyze(context, "en", PatternThresholds(**thresholds))


def test_expense_decomposition(example):
    analysis = analyze(FinancialContext.model_validate(example["context"]), "en", PatternThresholds())
    assert metrics(analysis, metric="net_flow_change")[0].value == -1_700_000
    assert metrics(analysis, metric="expenses_change")[0].value == 1_900_000
    assert metrics(analysis, metric="revenue_change")[0].value == 200_000
    assert metrics(analysis, metric="expense_increase_contribution_pct",
                   category="stock_purchases")[0].value == Decimal("89.47")
    assert {"CASHFLOW_COMPRESSION", "EXPENSE_GROWTH_PRESSURE", "EXPENSE_CONCENTRATION",
            "DOCUMENTATION_GAP"} <= patterns(analysis)
    assert analysis.patterns[0].pattern_code == "CASHFLOW_COMPRESSION"


def test_stable_grocery():
    analysis = analyze_periods(make_period(5), [make_period(m) for m in range(1, 5)])
    assert metrics(analysis, metric="revenue_variability_pct")[0].value == 0
    assert metrics(analysis, metric="net_flow_stddev")[0].value == 0
    assert patterns(analysis) == set()


def test_irregular_and_persistent_negative():
    history = [make_period(1), make_period(2, 12_000_000), make_period(3, 4_000_000),
               make_period(4, 3_000_000)]
    analysis = analyze_periods(make_period(5, 2_000_000, 4_100_000), history)
    assert {"REVENUE_VOLATILITY", "PERSISTENT_NEGATIVE_CASHFLOW",
            "REVENUE_EXPENSE_DIVERGENCE", "RECURRING_COST_PRESSURE"} <= patterns(analysis)
    assert metrics(analysis, metric="negative_flow_streak")[0].value == 2
    assert metrics(analysis, metric="revenue_decline_streak")[0].value == 3


@pytest.mark.parametrize("coverage", ["partial", "unknown"])
def test_incomplete_period_blocks_comparison(coverage):
    analysis = analyze_periods(dict(make_period(5), coverage=coverage), [make_period(4)])
    assert not metrics(analysis, metric="net_flow_change")
    assert "INCOMPLETE_FINANCIAL_HISTORY" in patterns(analysis)


def test_missing_intermediate_period_breaks_streak():
    analysis = analyze_periods(make_period(5, 2, 10), [make_period(3, 2, 10)])
    assert metrics(analysis, metric="negative_flow_streak")[0].value == 1
    assert "PERSISTENT_NEGATIVE_CASHFLOW" not in patterns(analysis)


def test_empty_period_and_zero_denominator():
    empty = dict(make_period(4, 0, 0), transaction_count=0, justified_count=0)
    analysis = analyze_periods(make_period(5, 0, 1000), [empty])
    assert not metrics(analysis, metric="net_flow_change")
    assert not metrics(analysis, metric="expense_to_revenue_pct")
    assert "INCOMPLETE_FINANCIAL_HISTORY" in patterns(analysis)


def test_short_history_no_anomaly_and_missing_category_not_zero():
    current = dict(make_period(5), expense_breakdown={"utilities": 500_000})
    past = dict(make_period(4), expense_breakdown={"rent": 400_000})
    analysis = analyze_periods(current, [past])
    assert not metrics(analysis, metric="category_expense_change")
    assert not metrics(analysis, metric="expense_period_outlier")
    assert metrics(analysis, metric="uncategorized_expenses")[0].value == 3_300_000
    assert metrics(analysis, metric="unallocated_expense_change")[0].value == 0


def test_anomalies_compare_historical_distribution_and_keep_possible_duplicates():
    history = [make_period(month, expenses=value) for month, value in
               enumerate((3_790_000, 3_800_000, 3_810_000, 3_820_000), start=1)]
    previous = [{"date": f"2026-04-{index + 1:02}", "direction": "expense", "category": "stock_purchases",
                 "amount_millimes": 10_000} for index in range(8)]
    large = {"date": "2026-05-10", "direction": "expense", "category": "stock_purchases",
             "amount_millimes": 200_000, "description": "fictional"}
    analysis = analyze_periods(make_period(5, expenses=8_000_000), history, [*previous, large, large])
    assert {"EXPENSE_SPIKE", "UNUSUAL_TRANSACTION", "DOCUMENTATION_GAP"} <= patterns(analysis)
    expense = metrics(analysis, metric="expense_period_outlier")[0]
    assert expense.method == "modified_z_median_mad"
    assert expense.reference_median_millimes == 3_805_000
    assert expense.reference_mad_millimes == 10_000
    unusual = metrics(analysis, metric="unusual_expense_transaction")
    assert len(unusual) == 2
    assert unusual[0].sample_size == 8
    assert unusual[0].method == "relative_deviation_zero_mad"
    assert metrics(analysis, metric="possible_duplicate_groups")[0].value == 1


def test_reconciled_observations_allow_gap_calculation():
    current = dict(make_period(5, 1000, 2000), transaction_count=2, justified_count=1)
    data = [
        {"date": "2026-05-01", "category": "sales", "direction": "revenue", "amount_millimes": 1000},
        {"date": "2026-05-31", "category": "stock", "direction": "expense", "amount_millimes": 2000},
    ]
    analysis = analyze_periods(current, transactions=data)
    assert metrics(analysis, metric="days_without_records")[0].value == 29
    assert metrics(analysis, metric="longest_recording_gap")[0].value == 29


def test_thresholds_can_suppress_hackathon_patterns(example):
    analysis = analyze(FinancialContext.model_validate(example["context"]), "en",
                       PatternThresholds(material_change_millimes=5_000_000, documented_share_pct=10))
    assert not {"CASHFLOW_COMPRESSION", "EXPENSE_GROWTH_PRESSURE", "DOCUMENTATION_GAP"} & patterns(analysis)


def test_invalid_timeline_inventory_and_amount(example):
    data = example["context"]
    data["history"][0]["period"]["end"] = "2026-05-01"
    with pytest.raises(ValidationError):
        FinancialContext.model_validate(data)
    data["history"] = []
    data["current"]["expense_breakdown"]["stock_purchases"] = 9_000_000
    with pytest.raises(ValidationError):
        FinancialContext.model_validate(data)
    data["current"]["expense_breakdown"] = {}
    data["current"]["expenses_millimes"] = "5720000"
    with pytest.raises(ValidationError):
        FinancialContext.model_validate(data)
