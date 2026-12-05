package tn.mizan.backend;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import tn.mizan.backend.security.JwtService;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.FinancialProfile;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.UserRepository;
import tn.mizan.backend.service.FinancialPassportGenerationService;
import tn.mizan.backend.service.FinancialPassportStorage;

import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** Real MariaDB/PDF check, enabled only against the isolated M4 demo schema. */
@EnabledIfSystemProperty(named = "mizan.demo.url", matches = "jdbc:mariadb://[^/]+/mizan_m4_demo_[A-Za-z0-9_]+")
@SpringBootTest
@AutoConfigureMockMvc
class M4DemoFinancialPassportPdfIT {
    private static final String DEMO_EMAIL = "m4-demo@mizan.test";
    private static final LocalDate START = LocalDate.of(2025, 9, 1);
    private static final LocalDate END = LocalDate.of(2026, 4, 30);

    @Autowired private UserRepository users;
    @Autowired private BusinessRepository businesses;
    @Autowired private FinancialPassportGenerationService generationService;
    @Autowired private FinancialPassportStorage storage;
    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwtService;
    @Autowired private ObjectMapper objectMapper;

    @DynamicPropertySource
    static void isolatedMariaDb(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty("mizan.demo.url"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USER", "root"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        registry.add("spring.datasource.driver-class-name", () -> "org.mariadb.jdbc.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MariaDBDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("app.jwt.secret", () -> "bWl6YW4tbTQtZGVtby10ZXN0LXNlY3JldC1mb3ItanV0LTIwMjY=");
        registry.add("mizan.storage.path", () -> Path.of("target", "m4-demo-pdf-storage").toAbsolutePath().toString());
    }

    @Test
    void generatesFourPagePdfFromTheSameMariaDbFinancialEngineSnapshot() throws Exception {
        var user = users.findByEmail(DEMO_EMAIL).orElseThrow();
        Business business = businesses.findByUserId(user.getId()).orElseThrow();
        FinancialProfile profile = generationService.generate(business.getId(), START, END);
        var metrics = profile.parseMetricsJson();
        assertThat(metrics.path("transactionCount").asLong()).isEqualTo(45);
        assertThat(metrics.path("totalRevenueMillimes").asLong()).isEqualTo(5_210_000L);
        assertThat(metrics.path("totalExpenseMillimes").asLong()).isEqualTo(3_390_000L);
        assertThat(metrics.path("netFlowMillimes").asLong()).isEqualTo(1_820_000L);
        assertThat(metrics.path("monthlySummaries")).hasSize(8);
        assertThat(metrics.path("revenueByCategoryMillimes").path("SALES").asLong()).isEqualTo(4_260_000L);
        assertThat(metrics.path("expenseByCategoryMillimes").path("STOCK_PURCHASE").asLong()).isEqualTo(2_250_000L);
        assertThat(metrics.path("byProvenance").path("DECLAREE").path("transactionCount").asLong()).isEqualTo(29);
        assertThat(metrics.path("byProvenance").path("JUSTIFIEE").path("transactionCount").asLong()).isEqualTo(16);
        var comparison = metrics.path("periodComparison");
        assertThat(comparison.path("revenues").path("absoluteChangeMillimes").asLong()).isEqualTo(810_000L);
        assertThat(comparison.path("revenues").path("percentageChange").decimalValue()).isEqualByComparingTo("36.82");
        assertThat(comparison.path("expenses").path("percentageChange").decimalValue()).isEqualByComparingTo("32.99");
        assertThat(comparison.path("netFlow").path("percentageChange").decimalValue()).isEqualByComparingTo("44.30");
        mvc.perform(get("/api/financial-passports"))
                .andExpect(status().isUnauthorized());
        String demoToken = jwtService.generateToken(user.getId(), user.getEmail());
        String requestJson = "{\"periodStart\":\"2025-09-01\",\"periodEnd\":\"2026-04-30\"}";
        MvcResult generated = mvc.perform(post("/api/financial-passports")
                        .header("Authorization", "Bearer " + demoToken)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(requestJson))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.metrics.totalRevenueMillimes").value(5_210_000))
                .andExpect(jsonPath("$.metrics.totalExpenseMillimes").value(3_390_000))
                .andExpect(jsonPath("$.metrics.netFlowMillimes").value(1_820_000))
                .andExpect(jsonPath("$.metrics.monthlySummaries").isArray())
                .andExpect(jsonPath("$.metrics.monthlySummaries.length()").value(8))
                .andReturn();
        JsonNode apiPassport = objectMapper.readTree(generated.getResponse().getContentAsByteArray());
        int apiProfileId = apiPassport.path("id").asInt();
        String apiSha256 = apiPassport.path("pdfSha256").asText();
        mvc.perform(get("/api/financial-passports").header("Authorization", "Bearer " + demoToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(apiProfileId))
                .andExpect(jsonPath("$[0].metrics.periodComparison.revenues.percentageChange").value(36.82));
        byte[] apiDownloadedPdf = mvc.perform(get("/api/financial-passports/{id}/pdf", apiProfileId)
                        .header("Authorization", "Bearer " + demoToken))
                .andExpect(status().isOk())
                .andExpect(content().contentType(org.springframework.http.MediaType.APPLICATION_PDF))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(apiDownloadedPdf)))
                .isEqualTo(apiSha256);
        var controlUser = users.findByEmail("m4-demo-control@mizan.test").orElseThrow();
        String controlToken = jwtService.generateToken(controlUser.getId(), controlUser.getEmail());
        mvc.perform(get("/api/financial-passports").header("Authorization", "Bearer " + controlToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
        String unknownToken = jwtService.generateToken(Integer.MAX_VALUE, "missing@mizan.test");
        mvc.perform(get("/api/financial-passports").header("Authorization", "Bearer " + unknownToken))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/financial-passports/{id}/pdf", apiProfileId)
                        .header("Authorization", "Bearer " + controlToken))
                .andExpect(status().isNotFound());
        byte[] bytes = apiDownloadedPdf;
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))
                .isEqualTo(apiSha256);
        Path output = Path.of("target", "m4-demo-financial-passport.pdf");
        Files.createDirectories(output.getParent());
        Files.write(output, bytes);

        try (PDDocument document = Loader.loadPDF(bytes)) {
            assertThat(document.getNumberOfPages()).isEqualTo(4);
            PDFRenderer renderer = new PDFRenderer(document);
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= 4; page++) {
                Path renderedPage = Path.of("target", "m4-demo-pdf-page-" + page + ".png");
                ImageIO.write(renderer.renderImageWithDPI(page - 1, 150), "png", renderedPage.toFile());
                stripper.setStartPage(page); stripper.setEndPage(page);
                String pageText = stripper.getText(document).trim();
                assertThat(pageText).as("PDF page %s has a section heading", page)
                        .contains(switch (page) {
                            case 1 -> "Synthèse financière";
                            case 2 -> "Performance financière";
                            case 3 -> "Analyse par catégorie";
                            case 4 -> "Méthodologie";
                            default -> throw new IllegalStateException("Unexpected page number");
                        });
                assertThat(Files.size(renderedPage)).as("rendered page %s image", page).isPositive();
            }
            stripper.setStartPage(1); stripper.setEndPage(4);
            String text = stripper.getText(document);
            assertThat(text).contains("Synthèse financière", "Performance financière", "Analyse par catégorie",
                    "Méthodologie", "5 210,000 TND", "3 390,000 TND", "1 820,000 TND",
                    "36,82 %", "32,99 %", "44,30 %", "Ventes", "Services", "Autres revenus",
                    "4 260,000 TND", "900,000 TND", "50,000 TND", "Achats de stock", "Loyer",
                    "Eau, électricité et services", "Taxes et frais", "2 250,000 TND", "800,000 TND",
                    "DÉCLARÉE", "JUSTIFIÉE", "4 310,000 TND", "2 590,000 TND", "900,000 TND",
                    "ne représente pas un", "bénéfice comptable", "sept. 2025", "oct. 2025", "nov. 2025", "déc. 2025",
                    "janv. 2026", "févr. 2026", "mars 2026", "avr. 2026",
                    "480,000 TND", "550,000 TND", "570,000 TND", "600,000 TND", "640,000 TND", "710,000 TND",
                    "800,000 TND", "860,000 TND", "Évolution mensuelle");
        }
        assertThat(Files.size(output)).isPositive();
        System.out.println("Extracted M4 PDF text excerpt: 5 210,000 TND | 3 390,000 TND | 1 820,000 TND | 2025-09-01 .. 2026-04-30 | 36,82% / 32,99% / 44,30%");
    }
}
