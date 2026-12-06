package tn.mizan.backend;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tn.mizan.backend.dto.FinancialSummary;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.repository.TransactionRepository;
import tn.mizan.backend.service.FinancialEngineService;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FinancialEngineServiceTest {
    private static final Integer BUSINESS_ID = 12;
    private static final LocalDate START = LocalDate.of(2026, 1, 1);
    private static final LocalDate END = LocalDate.of(2026, 1, 31);

    private TransactionRepository repository;
    private FinancialEngineService service;
    private Business business;

    @BeforeEach
    void setUp() {
        repository = mock(TransactionRepository.class);
        business = mock(Business.class);
        when(business.getId()).thenReturn(BUSINESS_ID);
        service = new FinancialEngineService(repository);
    }

    @Test
    void calculatesTotalsCategorySplitsAndProvenance() {
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 1), END)).thenReturn(List.of(
                transaction(Transaction.Type.REVENUE, 100_000, "SALES", Transaction.Provenance.DECLAREE, START),
                transaction(Transaction.Type.REVENUE, 250_000, "SALES", Transaction.Provenance.JUSTIFIEE, END),
                transaction(Transaction.Type.REVENUE, 50_000, "SERVICES", Transaction.Provenance.DECLAREE, START),
                transaction(Transaction.Type.EXPENSE, 80_000, "STOCK_PURCHASE", Transaction.Provenance.DECLAREE, START),
                transaction(Transaction.Type.EXPENSE, 20_000, "STOCK_PURCHASE", Transaction.Provenance.JUSTIFIEE, END),
                transaction(Transaction.Type.EXPENSE, 30_000, "RENT", Transaction.Provenance.JUSTIFIEE, START)));

        FinancialSummary summary = service.calculate(BUSINESS_ID, START, END);

        assertThat(summary.totalRevenueMillimes()).isEqualTo(400_000);
        assertThat(summary.totalExpenseMillimes()).isEqualTo(130_000);
        assertThat(summary.netFlowMillimes()).isEqualTo(270_000);
        assertThat(summary.transactionCount()).isEqualTo(6);
        assertThat(summary.revenueCount()).isEqualTo(3);
        assertThat(summary.expenseCount()).isEqualTo(3);
        assertThat(summary.revenueByCategoryMillimes()).containsExactlyInAnyOrderEntriesOf(
                java.util.Map.of("SALES", 350_000L, "SERVICES", 50_000L));
        assertThat(summary.expenseByCategoryMillimes()).containsExactlyInAnyOrderEntriesOf(
                java.util.Map.of("STOCK_PURCHASE", 100_000L, "RENT", 30_000L));
        assertThat(summary.revenueByCategoryMillimes()).doesNotContainKey("STOCK_PURCHASE");
        assertThat(summary.expenseByCategoryMillimes()).doesNotContainKey("SALES");
        assertThat(summary.byProvenance().get(Transaction.Provenance.DECLAREE))
                .isEqualTo(new FinancialSummary.ProvenanceSummary(3, 150_000, 80_000));
        assertThat(summary.byProvenance().get(Transaction.Provenance.JUSTIFIEE))
                .isEqualTo(new FinancialSummary.ProvenanceSummary(3, 250_000, 50_000));
        verify(repository).findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 1), END);
    }

    @Test
    void calculatesChronologicalMonthlyTotalsForTheRequestedPeriod() {
        LocalDate start = LocalDate.of(2026, 1, 1);
        LocalDate end = LocalDate.of(2026, 4, 30);
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 9, 1), end)).thenReturn(List.of(
                transaction(Transaction.Type.REVENUE, 500_000, "SALES", Transaction.Provenance.DECLAREE, start),
                transaction(Transaction.Type.EXPENSE, 320_000, "RENT", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2026, 1, 31)),
                transaction(Transaction.Type.REVENUE, 570_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 2, 28)),
                transaction(Transaction.Type.EXPENSE, 380_000, "STOCK_PURCHASE", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 2, 1)),
                transaction(Transaction.Type.REVENUE, 700_000, "SERVICES", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2026, 3, 1)),
                transaction(Transaction.Type.EXPENSE, 420_000, "RENT", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 3, 31)),
                transaction(Transaction.Type.REVENUE, 780_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 4, 30)),
                transaction(Transaction.Type.EXPENSE, 455_000, "STOCK_PURCHASE", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2026, 4, 1))));

        FinancialSummary summary = service.calculate(BUSINESS_ID, start, end);

        assertThat(summary.monthlySummaries()).containsExactly(
                new FinancialSummary.MonthlySummary(2026, 1, 500_000, 320_000, 180_000, 2, 1, 1),
                new FinancialSummary.MonthlySummary(2026, 2, 570_000, 380_000, 190_000, 2, 1, 1),
                new FinancialSummary.MonthlySummary(2026, 3, 700_000, 420_000, 280_000, 2, 1, 1),
                new FinancialSummary.MonthlySummary(2026, 4, 780_000, 455_000, 325_000, 2, 1, 1));
        assertThat(summary.totalRevenueMillimes()).isEqualTo(2_550_000);
        assertThat(summary.totalExpenseMillimes()).isEqualTo(1_575_000);
        assertThat(summary.periodComparison().previousPeriodStart()).isEqualTo(LocalDate.of(2025, 9, 1));
        assertThat(summary.periodComparison().previousPeriodEnd()).isEqualTo(LocalDate.of(2025, 12, 31));
    }

    @Test
    void includesEmptyMonthsAndCountsOneTransactionInItsMonth() {
        LocalDate start = LocalDate.of(2026, 1, 15);
        LocalDate end = LocalDate.of(2026, 3, 15);
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 11, 16), end)).thenReturn(List.of(
                transaction(Transaction.Type.REVENUE, 12_345, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 2, 1))));

        FinancialSummary summary = service.calculate(BUSINESS_ID, start, end);

        assertThat(summary.monthlySummaries()).containsExactly(
                new FinancialSummary.MonthlySummary(2026, 1, 0, 0, 0, 0, 0, 0),
                new FinancialSummary.MonthlySummary(2026, 2, 12_345, 0, 12_345, 1, 1, 0),
                new FinancialSummary.MonthlySummary(2026, 3, 0, 0, 0, 0, 0, 0));
    }

    @Test
    void monthlySeriesHonorsInclusiveDateBoundsAndExcludesDeletedAndOtherBusinessRows() {
        LocalDate start = LocalDate.of(2026, 1, 15);
        LocalDate end = LocalDate.of(2026, 2, 15);
        Transaction before = transaction(Transaction.Type.REVENUE, 100, "SALES", Transaction.Provenance.DECLAREE,
                start.minusDays(1));
        Transaction onStart = transaction(Transaction.Type.REVENUE, 200, "SALES", Transaction.Provenance.DECLAREE, start);
        Transaction onEnd = transaction(Transaction.Type.EXPENSE, 300, "RENT", Transaction.Provenance.JUSTIFIEE, end);
        Transaction after = transaction(Transaction.Type.EXPENSE, 400, "RENT", Transaction.Provenance.JUSTIFIEE,
                end.plusDays(1));
        Transaction deleted = transaction(Transaction.Type.REVENUE, 500, "SALES", Transaction.Provenance.DECLAREE, end);
        deleted.setDeletedAt(LocalDateTime.now());
        Transaction otherBusiness = transaction(Transaction.Type.REVENUE, 600, "SALES", Transaction.Provenance.DECLAREE, end);
        Business other = mock(Business.class);
        when(other.getId()).thenReturn(BUSINESS_ID + 1);
        otherBusiness.setBusiness(other);
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 14), end))
                .thenReturn(List.of(before, onStart, onEnd, after, deleted, otherBusiness));

        FinancialSummary summary = service.calculate(BUSINESS_ID, start, end);

        assertThat(summary.monthlySummaries()).containsExactly(
                new FinancialSummary.MonthlySummary(2026, 1, 200, 0, 200, 1, 1, 0),
                new FinancialSummary.MonthlySummary(2026, 2, 0, 300, -300, 1, 0, 1));
    }

    @Test
    void comparesAdjacentFullMonthPeriodsAndReportsDirections() {
        FinancialSummary summary = compareMonths(List.of(
                transaction(Transaction.Type.REVENUE, 200_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2025, 12, 15)),
                transaction(Transaction.Type.EXPENSE, 50_000, "RENT", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2025, 12, 20)),
                transaction(Transaction.Type.REVENUE, 150_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 1, 1)),
                transaction(Transaction.Type.EXPENSE, 60_000, "RENT", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2026, 1, 31))));

        FinancialSummary.PeriodComparison comparison = summary.periodComparison();

        assertThat(comparison.previousPeriodStart()).isEqualTo(LocalDate.of(2025, 12, 1));
        assertThat(comparison.previousPeriodEnd()).isEqualTo(LocalDate.of(2025, 12, 31));
        assertThat(comparison.revenues().previousMillimes()).isEqualTo(200_000);
        assertThat(comparison.revenues().currentMillimes()).isEqualTo(150_000);
        assertThat(comparison.revenues().absoluteChangeMillimes()).isEqualTo(-50_000);
        assertThat(comparison.revenues().percentageChange()).isEqualTo(new BigDecimal("-25.00"));
        assertThat(comparison.revenues().direction()).isEqualTo(FinancialSummary.Direction.DECREASE);
        assertThat(comparison.expenses().absoluteChangeMillimes()).isEqualTo(10_000);
        assertThat(comparison.expenses().percentageChange()).isEqualTo(new BigDecimal("20.00"));
        assertThat(comparison.expenses().direction()).isEqualTo(FinancialSummary.Direction.INCREASE);
        assertThat(comparison.netFlow().absoluteChangeMillimes()).isEqualTo(-60_000);
        assertThat(comparison.netFlow().direction()).isEqualTo(FinancialSummary.Direction.DECREASE);
    }

    @Test
    void reportsRevenueIncreaseAndDoesNotIncludeAnotherBusinessesBaseline() {
        Transaction otherBusinessRevenue = transaction(Transaction.Type.REVENUE, 900_000, "SALES",
                Transaction.Provenance.DECLAREE, LocalDate.of(2025, 12, 15));
        Business other = mock(Business.class);
        when(other.getId()).thenReturn(BUSINESS_ID + 1);
        otherBusinessRevenue.setBusiness(other);

        FinancialSummary summary = compareMonths(List.of(
                transaction(Transaction.Type.REVENUE, 100_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2025, 12, 10)),
                otherBusinessRevenue,
                transaction(Transaction.Type.REVENUE, 125_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 1, 10))));

        assertThat(summary.periodComparison().revenues().previousMillimes()).isEqualTo(100_000);
        assertThat(summary.periodComparison().revenues().currentMillimes()).isEqualTo(125_000);
        assertThat(summary.periodComparison().revenues().percentageChange()).isEqualTo(new BigDecimal("25.00"));
        assertThat(summary.periodComparison().revenues().direction()).isEqualTo(FinancialSummary.Direction.INCREASE);
    }

    @Test
    void unchangedValuesHaveZeroChangeAndZeroPercent() {
        FinancialSummary summary = compareMonths(List.of(
                transaction(Transaction.Type.REVENUE, 100_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2025, 12, 10)),
                transaction(Transaction.Type.EXPENSE, 40_000, "RENT", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2025, 12, 11)),
                transaction(Transaction.Type.REVENUE, 100_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 1, 10)),
                transaction(Transaction.Type.EXPENSE, 40_000, "RENT", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2026, 1, 11))));

        assertThat(summary.periodComparison().revenues().direction()).isEqualTo(FinancialSummary.Direction.UNCHANGED);
        assertThat(summary.periodComparison().revenues().absoluteChangeMillimes()).isZero();
        assertThat(summary.periodComparison().revenues().percentageChange()).isEqualTo(new BigDecimal("0.00"));
        assertThat(summary.periodComparison().expenses().direction()).isEqualTo(FinancialSummary.Direction.UNCHANGED);
        assertThat(summary.periodComparison().netFlow().direction()).isEqualTo(FinancialSummary.Direction.UNCHANGED);
    }

    @Test
    void zeroPreviousPeriodUsesNullPercentAndZeroCurrentPeriodIsAFullDecrease() {
        FinancialSummary fromZero = compareMonths(List.of(
                transaction(Transaction.Type.REVENUE, 100_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 1, 10)),
                transaction(Transaction.Type.EXPENSE, 25_000, "RENT", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2026, 1, 11))));
        assertThat(fromZero.periodComparison().revenues().percentageChange()).isNull();
        assertThat(fromZero.periodComparison().expenses().percentageChange()).isNull();
        assertThat(fromZero.periodComparison().netFlow().percentageChange()).isNull();
        assertThat(fromZero.periodComparison().revenues().direction()).isEqualTo(FinancialSummary.Direction.INCREASE);

        FinancialSummary toZero = compareMonths(List.of(
                transaction(Transaction.Type.REVENUE, 100_000, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2025, 12, 10)),
                transaction(Transaction.Type.EXPENSE, 25_000, "RENT", Transaction.Provenance.JUSTIFIEE,
                        LocalDate.of(2025, 12, 11))));
        assertThat(toZero.periodComparison().revenues().currentMillimes()).isZero();
        assertThat(toZero.periodComparison().revenues().percentageChange()).isEqualTo(new BigDecimal("-100.00"));
        assertThat(toZero.periodComparison().expenses().percentageChange()).isEqualTo(new BigDecimal("-100.00"));
        assertThat(toZero.periodComparison().netFlow().percentageChange()).isEqualTo(new BigDecimal("-100.00"));
    }

    @Test
    void roundsPercentagesToTwoDecimalPlacesHalfUp() {
        FinancialSummary summary = compareMonths(List.of(
                transaction(Transaction.Type.REVENUE, 3, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2025, 12, 10)),
                transaction(Transaction.Type.REVENUE, 4, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 1, 10))));

        assertThat(summary.periodComparison().revenues().percentageChange()).isEqualTo(new BigDecimal("33.33"));
    }

    @Test
    void detectsOverflowWhenComparingOppositeExtremeNetFlows() {
        assertThrows(ArithmeticException.class, () -> compareMonths(List.of(
                transaction(Transaction.Type.EXPENSE, Long.MAX_VALUE, "RENT", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2025, 12, 10)),
                transaction(Transaction.Type.REVENUE, Long.MAX_VALUE, "SALES", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2026, 1, 10)))));
    }

    @Test
    void previousPeriodQueryIsAdjacentAndOneQueryCoversBothPeriods() {
        compareMonths(List.of());

        verify(repository).findActiveByBusinessAndPeriod(BUSINESS_ID,
                LocalDate.of(2025, 12, 1), LocalDate.of(2026, 1, 31));
    }

    private FinancialSummary compareMonths(List<Transaction> rows) {
        LocalDate currentStart = LocalDate.of(2026, 1, 1);
        LocalDate currentEnd = LocalDate.of(2026, 1, 31);
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID,
                LocalDate.of(2025, 12, 1), currentEnd)).thenReturn(rows);
        return service.calculate(BUSINESS_ID, currentStart, currentEnd);
    }

    @Test
    void comparesFullMonthsAcrossFebruaryAndLeapYears() {
        for (int year : new int[]{2024, 2026}) {
            LocalDate start = LocalDate.of(year, 3, 1);
            LocalDate end = LocalDate.of(year, 3, 31);
            LocalDate previousStart = LocalDate.of(year, 2, 1);
            when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, previousStart, end))
                    .thenReturn(List.of(transaction(Transaction.Type.REVENUE, 123,
                            "SALES", Transaction.Provenance.DECLAREE, previousStart)));
            var summary = service.calculate(BUSINESS_ID, start, end);
            assertThat(summary.periodComparison().previousPeriodStart()).isEqualTo(previousStart);
            assertThat(summary.periodComparison().previousPeriodEnd()).isEqualTo(start.minusDays(1));
            assertThat(summary.periodComparison().revenues().previousMillimes()).isEqualTo(123);
        }
    }

    @Test
    void customPeriodComparisonHasTheSameInclusiveDayCount() {
        LocalDate start = LocalDate.of(2026, 1, 15);
        LocalDate end = LocalDate.of(2026, 3, 15);
        var previous = service.calculate(BUSINESS_ID, start, end).periodComparison();
        assertThat(previous.previousPeriodStart()).isEqualTo(LocalDate.of(2025, 11, 16));
        assertThat(java.time.temporal.ChronoUnit.DAYS.between(previous.previousPeriodStart(), previous.previousPeriodEnd()))
                .isEqualTo(java.time.temporal.ChronoUnit.DAYS.between(start, end));
    }

    @Test
    void negativeBaselineDoesNotProduceAMisleadingNetFlowPercentage() {
        var summary = compareMonths(List.of(
                transaction(Transaction.Type.EXPENSE, 100, "RENT", Transaction.Provenance.DECLAREE,
                        LocalDate.of(2025, 12, 10)),
                transaction(Transaction.Type.REVENUE, 100, "SALES", Transaction.Provenance.DECLAREE, START)));
        assertThat(summary.periodComparison().netFlow().absoluteChangeMillimes()).isEqualTo(200);
        assertThat(summary.periodComparison().netFlow().direction()).isEqualTo(FinancialSummary.Direction.INCREASE);
        assertThat(summary.periodComparison().netFlow().percentageChange()).isNull();
    }

    @Test
    void rejectsNonTndRowsRatherThanRelabelingThemAsTnd() {
        Transaction foreign = mock(Transaction.class);
        when(foreign.getBusiness()).thenReturn(business);
        when(foreign.getTransactionDate()).thenReturn(START);
        when(foreign.getCurrency()).thenReturn("EUR");
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 1), END))
                .thenReturn(List.of(foreign));
        assertThrows(IllegalStateException.class, () -> service.calculate(BUSINESS_ID, START, END));
    }

    @Test
    void returnsZeroesAndEmptyCategoriesWhenThereAreNoTransactions() {
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 1), END)).thenReturn(List.of());

        FinancialSummary summary = service.calculate(BUSINESS_ID, START, END);

        assertThat(summary.totalRevenueMillimes()).isZero();
        assertThat(summary.totalExpenseMillimes()).isZero();
        assertThat(summary.netFlowMillimes()).isZero();
        assertThat(summary.transactionCount()).isZero();
        assertThat(summary.revenueCount()).isZero();
        assertThat(summary.expenseCount()).isZero();
        assertThat(summary.revenueByCategoryMillimes()).isEmpty();
        assertThat(summary.expenseByCategoryMillimes()).isEmpty();
        assertThat(summary.byProvenance()).containsOnlyKeys(Transaction.Provenance.values());
        assertThat(summary.byProvenance().values()).allMatch(value -> value.transactionCount() == 0
                && value.revenueMillimes() == 0 && value.expenseMillimes() == 0);
    }

    @Test
    void excludesDeletedOutOfPeriodAndOtherBusinessRowsEvenIfRepositoryReturnsThem() {
        Transaction deleted = transaction(Transaction.Type.REVENUE, 700, "SALES", Transaction.Provenance.DECLAREE, START);
        deleted.setDeletedAt(LocalDateTime.now());
        Transaction beforePeriod = transaction(Transaction.Type.REVENUE, 800, "SALES", Transaction.Provenance.DECLAREE, START.minusDays(1));
        Transaction otherBusiness = transaction(Transaction.Type.REVENUE, 900, "SALES", Transaction.Provenance.DECLAREE, START);
        Business other = mock(Business.class);
        when(other.getId()).thenReturn(BUSINESS_ID + 1);
        otherBusiness.setBusiness(other);
        Transaction included = transaction(Transaction.Type.REVENUE, 1_000, "SALES", Transaction.Provenance.DECLAREE, START);
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 1), END))
                .thenReturn(List.of(deleted, beforePeriod, otherBusiness, included));

        FinancialSummary summary = service.calculate(BUSINESS_ID, START, END);

        assertThat(summary.totalRevenueMillimes()).isEqualTo(1_000);
        assertThat(summary.transactionCount()).isEqualTo(1);
    }

    @Test
    void rejectsInvalidInputs() {
        assertThrows(IllegalArgumentException.class, () -> service.calculate(null, START, END));
        assertThrows(IllegalArgumentException.class, () -> service.calculate(0, START, END));
        assertThrows(NullPointerException.class, () -> service.calculate(BUSINESS_ID, null, END));
        assertThrows(NullPointerException.class, () -> service.calculate(BUSINESS_ID, START, null));
        assertThrows(IllegalArgumentException.class, () -> service.calculate(BUSINESS_ID, END, START));
    }

    @Test
    void detectsAmountOverflow() {
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 1), END)).thenReturn(List.of(
                transaction(Transaction.Type.REVENUE, Long.MAX_VALUE, "SALES", Transaction.Provenance.DECLAREE, START),
                transaction(Transaction.Type.REVENUE, 1, "SALES", Transaction.Provenance.DECLAREE, END)));

        assertThrows(ArithmeticException.class, () -> service.calculate(BUSINESS_ID, START, END));
    }

    @Test
    void rejectsZeroAmount() {
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 1), END)).thenReturn(List.of(
                transaction(Transaction.Type.REVENUE, 0, "SALES", Transaction.Provenance.DECLAREE, START)));

        assertThrows(IllegalStateException.class, () -> service.calculate(BUSINESS_ID, START, END));
    }

    @Test
    void rejectsNegativeAmount() {
        when(repository.findActiveByBusinessAndPeriod(BUSINESS_ID, LocalDate.of(2025, 12, 1), END)).thenReturn(List.of(
                transaction(Transaction.Type.REVENUE, -1, "SALES", Transaction.Provenance.DECLAREE, START)));

        assertThrows(IllegalStateException.class, () -> service.calculate(BUSINESS_ID, START, END));
    }

    private Transaction transaction(Transaction.Type type, long amount, String category,
                                     Transaction.Provenance provenance, LocalDate date) {
        Transaction transaction = new Transaction();
        transaction.setBusiness(business);
        transaction.setType(type);
        transaction.setAmountMillimes(amount);
        transaction.setCategory(category);
        transaction.setProvenance(provenance);
        transaction.setTransactionDate(date);
        return transaction;
    }
}
