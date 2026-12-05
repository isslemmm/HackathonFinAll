package tn.mizan.backend.controller;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.mizan.backend.financial.FinancialAiClient;
import tn.mizan.backend.financial.FinancialContext;
import tn.mizan.backend.financial.FinancialContextService;
import tn.mizan.backend.security.MerchantIdentity;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

@RestController
@RequestMapping("/api/ai")
public class FinancialAiController {
    private final FinancialContextService contexts;
    private final FinancialAiClient ai;

    public FinancialAiController(FinancialContextService contexts, FinancialAiClient ai) {
        this.contexts = contexts;
        this.ai = ai;
    }

    public record MonitorInput(
            YearMonth month,
            @Min(0) @Max(24) Integer historyMonths,
            @Pattern(regexp = "fr|en") String language,
            @Min(1) @Max(11) Integer maxInsights
    ) {}

    public record AdvisorInput(
            YearMonth month,
            @Min(0) @Max(24) Integer historyMonths,
            @Pattern(regexp = "fr|en") String language,
            @NotBlank @Size(max = 1000) String question,
            @Size(max = 6) List<@NotNull @Valid Turn> history,
            @Size(max = 100) String previousInsightId,
            @Valid Scenario scenario
    ) {}

    public record Turn(
            @NotNull @Pattern(regexp = "merchant|advisor") String role,
            @NotBlank @Size(max = 500) String text
    ) {}

    public record Scenario(
            @NotNull @Pattern(regexp = "revenue|expenses|expense_category|one_time_expense") String target,
            @Pattern(regexp = "[a-z][a-z0-9_]{0,39}") String category,
            @Min(-1_000_000_000_000_000L) @Max(1_000_000_000_000_000L) Long changeMillimes,
            @DecimalMin("-100") @DecimalMax("1000") @Digits(integer = 4, fraction = 4) BigDecimal changePercent
    ) {
        @AssertTrue(message = "Provide one adjustment and the category when required")
        @JsonIgnore
        public boolean isConsistent() {
            return (changeMillimes != null) != (changePercent != null)
                    && "expense_category".equals(target) == (category != null)
                    && (!"one_time_expense".equals(target) || (changeMillimes != null && changeMillimes > 0));
        }
    }

    private record MonitorRequest(
            FinancialContext context, String language, @JsonProperty("max_insights") int maxInsights
    ) {}

    private record AdvisorRequest(
            FinancialContext context, String language, String question, List<Turn> history,
            @JsonProperty("previous_insight_id") String previousInsightId, ScenarioRequest scenario
    ) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record ScenarioRequest(
            String target, String category,
            @JsonProperty("change_millimes") Long changeMillimes,
            @JsonProperty("change_percent") BigDecimal changePercent
    ) {}

    @PostMapping("/monitor/analyze")
    public JsonNode monitor(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody MonitorInput input) {
        var context = contexts.build(MerchantIdentity.userId(jwt), input.month(), input.historyMonths());
        return ai.monitor(new MonitorRequest(context, language(input.language()),
                input.maxInsights() == null ? 3 : input.maxInsights()));
    }

    @PostMapping("/advisor/ask")
    public JsonNode advisor(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AdvisorInput input) {
        var context = contexts.build(MerchantIdentity.userId(jwt), input.month(), input.historyMonths());
        Scenario scenario = input.scenario();
        var adjustment = scenario == null ? null : new ScenarioRequest(
                scenario.target(), scenario.category(), scenario.changeMillimes(), scenario.changePercent());
        return ai.advisor(new AdvisorRequest(context, language(input.language()), input.question(),
                input.history() == null ? List.of() : input.history(), input.previousInsightId(), adjustment));
    }

    private static String language(String language) {
        return language == null ? "fr" : language;
    }
}
