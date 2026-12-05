package tn.mizan.backend.financial;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public record FinancialContext(
        Activity business,
        String currency,
        LedgerPeriod current,
        List<LedgerPeriod> history,
        List<Observation> transactions
) {
    public record Activity(@JsonProperty("activity_type") String activityType) {}

    public record Period(LocalDate start, LocalDate end, String cadence) {}

    public record LedgerPeriod(
            Period period,
            @JsonProperty("revenue_millimes") long revenueMillimes,
            @JsonProperty("expenses_millimes") long expensesMillimes,
            String coverage,
            @JsonProperty("ledger_coverage") String ledgerCoverage,
            @JsonProperty("expense_breakdown") Map<String, Long> expenseBreakdown,
            @JsonProperty("transaction_count") int transactionCount,
            @JsonProperty("justified_count") int justifiedCount,
            @JsonProperty("longest_recording_gap_days") int longestRecordingGapDays
    ) {}

    public record Observation(
            LocalDate date,
            String direction,
            String category,
            @JsonProperty("amount_millimes") long amountMillimes
    ) {}
}
