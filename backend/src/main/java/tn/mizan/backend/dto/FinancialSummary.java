package tn.mizan.backend.dto;

import tn.mizan.backend.entity.Transaction;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Immutable deterministic financial summary for one business and inclusive period. */
public record FinancialSummary(
        Integer businessId,
        LocalDate periodStart,
        LocalDate periodEnd,
        long totalRevenueMillimes,
        long totalExpenseMillimes,
        long netFlowMillimes,
        long transactionCount,
        long revenueCount,
        long expenseCount,
        Map<String, Long> revenueByCategoryMillimes,
        Map<String, Long> expenseByCategoryMillimes,
        Map<Transaction.Provenance, ProvenanceSummary> byProvenance,
        List<MonthlySummary> monthlySummaries,
        PeriodComparison periodComparison) {

    public FinancialSummary {
        revenueByCategoryMillimes = Map.copyOf(revenueByCategoryMillimes);
        expenseByCategoryMillimes = Map.copyOf(expenseByCategoryMillimes);
        byProvenance = Map.copyOf(byProvenance);
        monthlySummaries = List.copyOf(monthlySummaries);
    }

    /** Preserves source compatibility for callers that construct the pre-trend summary shape. */
    public FinancialSummary(Integer businessId, LocalDate periodStart, LocalDate periodEnd,
                            long totalRevenueMillimes, long totalExpenseMillimes, long netFlowMillimes,
                            long transactionCount, long revenueCount, long expenseCount,
                            Map<String, Long> revenueByCategoryMillimes,
                            Map<String, Long> expenseByCategoryMillimes,
                            Map<Transaction.Provenance, ProvenanceSummary> byProvenance) {
        this(businessId, periodStart, periodEnd, totalRevenueMillimes, totalExpenseMillimes, netFlowMillimes,
                transactionCount, revenueCount, expenseCount, revenueByCategoryMillimes,
                expenseByCategoryMillimes, byProvenance, List.of(), null);
    }

    /** Preserves callers that construct summaries with monthly trends but no period comparison. */
    public FinancialSummary(Integer businessId, LocalDate periodStart, LocalDate periodEnd,
                            long totalRevenueMillimes, long totalExpenseMillimes, long netFlowMillimes,
                            long transactionCount, long revenueCount, long expenseCount,
                            Map<String, Long> revenueByCategoryMillimes,
                            Map<String, Long> expenseByCategoryMillimes,
                            Map<Transaction.Provenance, ProvenanceSummary> byProvenance,
                            List<MonthlySummary> monthlySummaries) {
        this(businessId, periodStart, periodEnd, totalRevenueMillimes, totalExpenseMillimes, netFlowMillimes,
                transactionCount, revenueCount, expenseCount, revenueByCategoryMillimes,
                expenseByCategoryMillimes, byProvenance, monthlySummaries, null);
    }

    public record ProvenanceSummary(long transactionCount, long revenueMillimes, long expenseMillimes) {}

    public record MonthlySummary(int year, int month,
                                 long totalRevenueMillimes, long totalExpenseMillimes, long netFlowMillimes,
                                 long transactionCount, long revenueCount, long expenseCount) {}

    public record PeriodComparison(LocalDate previousPeriodStart, LocalDate previousPeriodEnd,
                                   MetricComparison revenues, MetricComparison expenses,
                                   MetricComparison netFlow) {}

    public record MetricComparison(long previousMillimes, long currentMillimes,
                                   long absoluteChangeMillimes, BigDecimal percentageChange,
                                   Direction direction) {}

    public enum Direction { INCREASE, DECREASE, UNCHANGED }
}
