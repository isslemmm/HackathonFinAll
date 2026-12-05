package tn.mizan.backend.dto;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

public record FinancialPassportGenerationRequest(
        @NotNull LocalDate periodStart,
        @NotNull LocalDate periodEnd) {}
