package tn.mizan.backend.dto;

import tn.mizan.backend.entity.FinancialProfile;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;

public record FinancialPassportGenerationResponse(
        Integer id,
        LocalDate periodStart,
        LocalDate periodEnd,
        LocalDateTime generatedAt,
        String engineVersion,
        String pdfSha256,
        Map<String, Object> metrics,
        String downloadUrl) {
    public static FinancialPassportGenerationResponse from(FinancialProfile profile) {
        return new FinancialPassportGenerationResponse(profile.getId(), profile.getPeriodStart(), profile.getPeriodEnd(),
                profile.getGeneratedAt(), profile.getEngineVersion(), profile.getPdfSha256(),
                profile.parseMetricsMap(), "/api/financial-passports/" + profile.getId() + "/pdf");
    }
}
