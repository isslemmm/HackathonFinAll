package tn.mizan.backend.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.mizan.backend.dto.FinancialSummary;
import tn.mizan.backend.dto.FinancialSummary.Direction;
import tn.mizan.backend.dto.FinancialSummary.MetricComparison;
import tn.mizan.backend.dto.FinancialSummary.PeriodComparison;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.TransactionRepository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.YearMonth;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

@Service
@Transactional(readOnly = true)
public class FinancialEngineService {
    private final TransactionRepository transactions;

    public FinancialEngineService(TransactionRepository transactions) {
        this.transactions = transactions;
    }

    public FinancialSummary calculate(Integer businessId, LocalDate periodStart, LocalDate periodEnd) {
        if (businessId == null || businessId <= 0) {
            throw new IllegalArgumentException("businessId must be a positive integer");
        }
        Objects.requireNonNull(periodStart, "periodStart is required");
        Objects.requireNonNull(periodEnd, "periodEnd is required");
        if (periodStart.isAfter(periodEnd)) {
            throw new IllegalArgumentException("periodStart must be on or before periodEnd");
        }

        PeriodBounds previousPeriod = previousPeriod(periodStart, periodEnd);
        List<Transaction> periodTransactions = transactions.findActiveByBusinessAndPeriod(
                businessId, previousPeriod.start(), periodEnd);
        Accumulator previous = new Accumulator(previousPeriod.start(), previousPeriod.end());
        Accumulator current = new Accumulator(periodStart, periodEnd);
        if (periodTransactions != null) {
            for (Transaction transaction : periodTransactions) {
                if (!isInScope(transaction, businessId, previousPeriod.start(), periodEnd)) continue;
                if (!transaction.getTransactionDate().isAfter(previousPeriod.end())) previous.accept(transaction);
                else current.accept(transaction);
            }
        }
        PeriodComparison comparison = compare(previousPeriod, previous, current);
        return current.toSummary(businessId, periodStart, periodEnd, comparison);
    }

    private static PeriodBounds previousPeriod(LocalDate periodStart, LocalDate periodEnd) {
        try {
            // Full calendar months compare to full calendar months, including February.
            // Custom inclusive windows compare to the same number of calendar days.
            LocalDate previousEnd = periodStart.minusDays(1);
            YearMonth first = YearMonth.from(periodStart);
            YearMonth last = YearMonth.from(periodEnd);
            LocalDate previousStart = periodStart.equals(first.atDay(1)) && periodEnd.equals(last.atEndOfMonth())
                    ? periodStart.minusMonths(first.until(last, ChronoUnit.MONTHS) + 1)
                    : periodStart.minusDays(ChronoUnit.DAYS.between(periodStart, periodEnd) + 1);
            return new PeriodBounds(previousStart, previousEnd);
        } catch (DateTimeException ex) {
            throw new IllegalArgumentException("Cannot derive an adjacent previous period for these dates", ex);
        }
    }

    private static PeriodComparison compare(PeriodBounds previousPeriod, Accumulator previous, Accumulator current) {
        return new PeriodComparison(previousPeriod.start(), previousPeriod.end(),
                compare(previous.revenue, current.revenue),
                compare(previous.expense, current.expense),
                compare(Math.subtractExact(previous.revenue, previous.expense),
                        Math.subtractExact(current.revenue, current.expense)));
    }

    private static MetricComparison compare(long previous, long current) {
        long change = Math.subtractExact(current, previous);
        Direction direction = change > 0 ? Direction.INCREASE : change < 0 ? Direction.DECREASE : Direction.UNCHANGED;
        BigDecimal percentage = previous <= 0 ? null : BigDecimal.valueOf(change)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(previous), 2, RoundingMode.HALF_UP);
        return new MetricComparison(previous, current, change, percentage, direction);
    }

    private boolean isInScope(Transaction transaction, Integer businessId, LocalDate periodStart, LocalDate periodEnd) {
        if (transaction == null || transaction.getDeletedAt() != null) return false;
        if (transaction.getBusiness() == null || !businessId.equals(transaction.getBusiness().getId())) return false;
        LocalDate date = transaction.getTransactionDate();
        return date != null && !date.isBefore(periodStart) && !date.isAfter(periodEnd);
    }

    private static final class Accumulator {
        private long revenue;
        private long expense;
        private long transactionCount;
        private long revenueCount;
        private long expenseCount;
        private final Map<String, Long> revenueByCategory = new HashMap<>();
        private final Map<String, Long> expenseByCategory = new HashMap<>();
        private final Map<YearMonth, MonthlyAccumulator> monthly = new TreeMap<>();
        private final Map<Transaction.Provenance, ProvenanceAccumulator> provenance =
                new EnumMap<>(Transaction.Provenance.class);

        private Accumulator(LocalDate start, LocalDate end) {
            for (Transaction.Provenance source : Transaction.Provenance.values()) {
                provenance.put(source, new ProvenanceAccumulator());
            }
            YearMonth month = YearMonth.from(start);
            YearMonth finalMonth = YearMonth.from(end);
            while (true) {
                monthly.put(month, new MonthlyAccumulator());
                if (month.equals(finalMonth)) break;
                month = month.plusMonths(1);
            }
        }

        private void accept(Transaction transaction) {
            if (!"TND".equals(transaction.getCurrency())) {
                throw new IllegalStateException("Only TND transactions can be summarized");
            }
            long amount = transaction.getAmountMillimes();
            if (amount <= 0) throw new IllegalStateException("Transaction amount must be positive");
            String category = Objects.requireNonNull(transaction.getCategory(), "Transaction category is required");
            Transaction.Provenance source = Objects.requireNonNull(transaction.getProvenance(), "Transaction provenance is required");
            ProvenanceAccumulator sourceTotals = provenance.get(source);
            MonthlyAccumulator monthTotals = monthly.get(YearMonth.from(transaction.getTransactionDate()));

            transactionCount = Math.addExact(transactionCount, 1);
            sourceTotals.transactionCount = Math.addExact(sourceTotals.transactionCount, 1);
            monthTotals.transactionCount = Math.addExact(monthTotals.transactionCount, 1);
            switch (Objects.requireNonNull(transaction.getType(), "Transaction type is required")) {
                case REVENUE -> {
                    revenue = Math.addExact(revenue, amount);
                    revenueCount = Math.addExact(revenueCount, 1);
                    revenueByCategory.merge(category, amount, Math::addExact);
                    sourceTotals.revenue = Math.addExact(sourceTotals.revenue, amount);
                    monthTotals.revenue = Math.addExact(monthTotals.revenue, amount);
                    monthTotals.revenueCount = Math.addExact(monthTotals.revenueCount, 1);
                }
                case EXPENSE -> {
                    expense = Math.addExact(expense, amount);
                    expenseCount = Math.addExact(expenseCount, 1);
                    expenseByCategory.merge(category, amount, Math::addExact);
                    sourceTotals.expense = Math.addExact(sourceTotals.expense, amount);
                    monthTotals.expense = Math.addExact(monthTotals.expense, amount);
                    monthTotals.expenseCount = Math.addExact(monthTotals.expenseCount, 1);
                }
            }
        }

        private FinancialSummary toSummary(Integer businessId, LocalDate start, LocalDate end,
                                           PeriodComparison comparison) {
            Map<Transaction.Provenance, FinancialSummary.ProvenanceSummary> bySource =
                    new EnumMap<>(Transaction.Provenance.class);
            provenance.forEach((source, totals) -> bySource.put(source,
                    new FinancialSummary.ProvenanceSummary(totals.transactionCount, totals.revenue, totals.expense)));
            List<FinancialSummary.MonthlySummary> monthlySummaries = monthly.entrySet().stream()
                    .map(entry -> new FinancialSummary.MonthlySummary(entry.getKey().getYear(),
                            entry.getKey().getMonthValue(), entry.getValue().revenue, entry.getValue().expense,
                            Math.subtractExact(entry.getValue().revenue, entry.getValue().expense),
                            entry.getValue().transactionCount, entry.getValue().revenueCount,
                            entry.getValue().expenseCount))
                    .toList();
            return new FinancialSummary(businessId, start, end, revenue, expense,
                    Math.subtractExact(revenue, expense), transactionCount, revenueCount, expenseCount,
                    revenueByCategory, expenseByCategory, bySource, monthlySummaries, comparison);
        }
    }

    private static final class ProvenanceAccumulator {
        private long transactionCount;
        private long revenue;
        private long expense;
    }

    private static final class MonthlyAccumulator {
        private long transactionCount;
        private long revenueCount;
        private long expenseCount;
        private long revenue;
        private long expense;
    }

    private record PeriodBounds(LocalDate start, LocalDate end) {}
}
