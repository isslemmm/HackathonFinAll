package tn.mizan.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import tn.mizan.backend.dto.FinancialSummary;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.entity.FinancialProfile;

import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.assertj.core.api.Assertions.assertThat;

class FinancialProfileJsonTest {
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    @Test
    void validatesSerializesAndDeserializesMetricsJson() throws Exception {
        FinancialProfile profile = new FinancialProfile();
        profile.setMetricsJson("{\"revenue\":1234,\"currency\":\"TND\"}");
        String persisted = profile.getMetricsJson();
        JsonNode parsed = profile.parseMetricsJson();
        String serializedAgain = objectMapper.writeValueAsString(parsed);

        assertThat(persisted).isEqualTo("{\"revenue\":1234,\"currency\":\"TND\"}");
        assertThat(objectMapper.readTree(serializedAgain)).isEqualTo(objectMapper.readTree(persisted));
        assertThrows(IllegalArgumentException.class, () -> profile.setMetricsJson("{invalid"));
        assertThrows(IllegalArgumentException.class, () -> profile.setMetricsJson(""));
    }

    @Test
    void monthlySummariesAreIncludedInPassportMetricsJson() throws Exception {
        FinancialSummary summary = new FinancialSummary(12, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 28),
                20_000, 5_000, 15_000, 2, 1, 1, Map.of("SALES", 20_000L), Map.of("RENT", 5_000L),
                Map.of(Transaction.Provenance.DECLAREE,
                        new FinancialSummary.ProvenanceSummary(2, 20_000, 5_000)),
                List.of(new FinancialSummary.MonthlySummary(2026, 1, 20_000, 5_000, 15_000, 2, 1, 1),
                        new FinancialSummary.MonthlySummary(2026, 2, 0, 0, 0, 0, 0, 0)),
                new FinancialSummary.PeriodComparison(LocalDate.of(2025, 11, 1), LocalDate.of(2025, 12, 31),
                        new FinancialSummary.MetricComparison(10_000, 20_000, 10_000,
                                new BigDecimal("100.00"), FinancialSummary.Direction.INCREASE),
                        new FinancialSummary.MetricComparison(5_000, 5_000, 0,
                                new BigDecimal("0.00"), FinancialSummary.Direction.UNCHANGED),
                        new FinancialSummary.MetricComparison(5_000, 15_000, 10_000,
                                new BigDecimal("200.00"), FinancialSummary.Direction.INCREASE)));
        FinancialProfile profile = new FinancialProfile();
        profile.setMetricsFromNode(objectMapper.valueToTree(summary));

        JsonNode monthly = profile.parseMetricsJson().path("monthlySummaries");

        assertThat(monthly.isArray()).isTrue();
        assertThat(monthly.size()).isEqualTo(2);
        assertThat(monthly.get(0).path("month").asInt()).isEqualTo(1);
        assertThat(monthly.get(0).path("netFlowMillimes").asLong()).isEqualTo(15_000);
        assertThat(monthly.get(1).path("month").asInt()).isEqualTo(2);
        assertThat(monthly.get(1).path("transactionCount").asLong()).isZero();
        JsonNode comparison = profile.parseMetricsJson().path("periodComparison");
        assertThat(comparison.path("previousPeriodStart").asText()).isEqualTo("2025-11-01");
        assertThat(comparison.path("revenues").path("absoluteChangeMillimes").asLong()).isEqualTo(10_000);
        assertThat(comparison.path("revenues").path("percentageChange").decimalValue())
                .isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(comparison.path("expenses").path("direction").asText()).isEqualTo("UNCHANGED");
    }
}
