package tn.mizan.backend;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;
import org.thymeleaf.templatemode.TemplateMode;
import tn.mizan.backend.dto.FinancialSummary;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.service.FinancialPassportPdfService;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FinancialPassportPdfServiceTest {
    private static final FinancialPassportPdfService service = service();
    private final LocalDateTime generatedAt = LocalDateTime.of(2026, 12, 5, 14, 30);

    @AfterAll
    static void closeBrowser() { service.shutdown(); }

    @Test
    void absentConfiguredBrowserFailsLazilyWithInstallationInstructions() {
        FinancialPassportPdfService unavailable = service("target/missing-chromium/chrome.exe");
        try {
            var failure = assertThrows(FinancialPassportPdfService.RendererUnavailableException.class,
                    () -> unavailable.generate(business(), demoSummary(), generatedAt));
            assertThat(failure.getMessage()).contains("install chromium --only-shell", "MIZAN_CHROMIUM_PATH");
        } finally {
            unavailable.shutdown();
        }
    }

    @Test
    void rendersStandardFourPagePassportFromEngineSnapshot() throws IOException {
        FinancialSummary summary = demoSummary();
        byte[] pdf = service.generate(business(), summary, generatedAt);
        java.nio.file.Files.write(java.nio.file.Path.of("target", "unit-financial-passport.pdf"), pdf);

        try (PDDocument document = Loader.loadPDF(pdf)) {
            var renderer = new org.apache.pdfbox.rendering.PDFRenderer(document);
            for (int i = 0; i < document.getNumberOfPages(); i++) {
                javax.imageio.ImageIO.write(renderer.renderImageWithDPI(i, 100), "png",
                        java.nio.file.Path.of("target", "unit-passport-page-" + (i + 1) + ".png").toFile());
            }
            assertThat(document.getNumberOfPages()).isEqualTo(4);
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= 4; page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                assertThat(stripper.getText(document).trim()).as("page %s has content", page).isNotEmpty();
            }
            stripper.setStartPage(1); stripper.setEndPage(4);
            String text = stripper.getText(document);
            assertThat(text).contains("Synthèse financière", "Performance financière", "Analyse par catégorie",
                    "Méthodologie", "5 210,000 TND", "3 390,000 TND", "1 820,000 TND",
                    "36,82 %", "44,30 %", "Ventes", "Achats de stock", "DÉCLARÉE", "JUSTIFIÉE",
                    "ne représente pas un", "bénéfice comptable", "01 / 04", "04 / 04");
            assertThat(text).contains("sept. 2025", "avr. 2026", "480,000 TND", "860,000 TND",
                    "2 200,000 TND", "3 010,000 TND");
        }
    }

    @Test
    void includesZeroValuesAndEmptyPeriodNotes() throws IOException {
        FinancialSummary empty = new FinancialSummary(7, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30),
                0, 0, 0, 0, 0, 0, Map.of(), Map.of(), Map.of());
        try (PDDocument document = Loader.loadPDF(service.generate(business(), empty, generatedAt))) {
            assertThat(document.getNumberOfPages()).isEqualTo(4);
            assertThat(new PDFTextStripper().getText(document)).contains("0,000 TND", "Aucune série mensuelle");
        }
    }

    @Test
    void preservesAllRowsWhenCategoryTablesRequireContinuationPages() throws IOException {
        FinancialSummary base = demoSummary();
        Map<String, Long> many = new HashMap<>();
        for (int i = 1; i <= 180; i++) many.put("DEMO_CATEGORY_" + i, (long) i * 1_000L);
        FinancialSummary expanded = new FinancialSummary(base.businessId(), base.periodStart(), base.periodEnd(),
                base.totalRevenueMillimes(), base.totalExpenseMillimes(), base.netFlowMillimes(), base.transactionCount(),
                base.revenueCount(), base.expenseCount(), many, base.expenseByCategoryMillimes(), base.byProvenance(),
                base.monthlySummaries(), base.periodComparison());

        try (PDDocument document = Loader.loadPDF(service.generate(business(), expanded, generatedAt))) {
            assertThat(document.getNumberOfPages()).isGreaterThan(4);
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page); stripper.setEndPage(page);
                assertThat(stripper.getText(document).trim()).as("continuation page %s is not blank", page).isNotEmpty();
            }
            stripper.setStartPage(1); stripper.setEndPage(document.getNumberOfPages());
            String text = stripper.getText(document);
            for (int i = 1; i <= 180; i++) assertThat(text).contains("demo category " + i);
        }
    }

    private static FinancialSummary demoSummary() {
        List<FinancialSummary.MonthlySummary> monthly = List.of(
                month(2025, 9, 480000, 320000, 4), month(2025, 10, 550000, 365000, 6),
                month(2025, 11, 570000, 370000, 5), month(2025, 12, 600000, 400000, 5),
                month(2026, 1, 640000, 425000, 6), month(2026, 2, 710000, 465000, 6),
                month(2026, 3, 800000, 505000, 7), month(2026, 4, 860000, 540000, 6));
        var comparison = new FinancialSummary.PeriodComparison(LocalDate.of(2025, 9, 1), LocalDate.of(2025, 12, 31),
                metric(2200000, 3010000, 810000, "36.82"), metric(1455000, 1935000, 480000, "32.99"),
                metric(745000, 1075000, 330000, "44.30"));
        return new FinancialSummary(1, LocalDate.of(2025, 9, 1), LocalDate.of(2026, 4, 30),
                5210000, 3390000, 1820000, 45, 24, 21,
                Map.of("SALES", 4260000L, "SERVICES", 900000L, "OTHER_INCOME", 50000L),
                Map.of("STOCK_PURCHASE", 2250000L, "RENT", 800000L, "UTILITIES", 165000L,
                        "TRANSPORT", 50000L, "TAXES_FEES", 15000L, "SALARIES", 50000L, "EQUIPMENT", 60000L),
                Map.of(Transaction.Provenance.DECLAREE, new FinancialSummary.ProvenanceSummary(29, 4310000, 2590000),
                        Transaction.Provenance.JUSTIFIEE, new FinancialSummary.ProvenanceSummary(16, 900000, 800000)),
                monthly, comparison);
    }

    private static FinancialSummary.MonthlySummary month(int year, int month, long revenue, long expense, long count) {
        return new FinancialSummary.MonthlySummary(year, month, revenue, expense, revenue - expense, count,
                count / 2, count - count / 2);
    }

    private static FinancialSummary.MetricComparison metric(long previous, long current, long change, String percent) {
        return new FinancialSummary.MetricComparison(previous, current, change, new BigDecimal(percent),
                change > 0 ? FinancialSummary.Direction.INCREASE : change < 0 ? FinancialSummary.Direction.DECREASE
                        : FinancialSummary.Direction.UNCHANGED);
    }

    private static Business business() {
        Business business = new Business();
        business.setName("Epicerie M4 Demo");
        business.setActivityType("EPICERIE");
        business.setGovernorate("ARIANA");
        business.setDelegation("ARIANA VILLE");
        business.setActivityStartYear((short) 2020);
        return business;
    }

    private static FinancialPassportPdfService service() {
        return service("");
    }

    private static FinancialPassportPdfService service(String chromiumPath) {
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCharacterEncoding("UTF-8");
        SpringTemplateEngine engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        return new FinancialPassportPdfService(engine, chromiumPath);
    }
}
