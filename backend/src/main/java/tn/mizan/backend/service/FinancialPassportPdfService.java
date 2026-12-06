package tn.mizan.backend.service;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.Media;
import com.microsoft.playwright.options.Margin;
import com.microsoft.playwright.options.WaitUntilState;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import tn.mizan.backend.dto.FinancialSummary;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.Transaction;

import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Renders the engine snapshot through a local Thymeleaf template and headless Chromium. */
@Service
public class FinancialPassportPdfService {
    private static final Locale FRENCH = Locale.forLanguageTag("fr-TN");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", FRENCH);
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMM yyyy", FRENCH);
    private static final DateTimeFormatter GENERATED = DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm", FRENCH);

    private final SpringTemplateEngine templateEngine;
    private final String chromiumPath;
    private final Object browserLock = new Object();
    private Playwright playwright;
    private Browser browser;

    public FinancialPassportPdfService(SpringTemplateEngine templateEngine,
                                       @Value("${mizan.pdf.chromium-path:}") String chromiumPath) {
        this.templateEngine = templateEngine;
        this.chromiumPath = chromiumPath == null ? "" : chromiumPath.trim();
    }

    public byte[] generate(Business business, FinancialSummary summary, LocalDateTime generatedAt) {
        if (business == null || summary == null || generatedAt == null) {
            throw new IllegalArgumentException("Business, FinancialSummary and generatedAt are required");
        }
        try {
            String html = templateEngine.process("financial-passport", createContext(business, summary, generatedAt));
            synchronized (browserLock) {
                Browser activeBrowser = browser();
                Page page = activeBrowser.newPage();
                try {
                    page.context().setOffline(true);
                    page.route("**/*", Route::abort);
                    page.emulateMedia(new Page.EmulateMediaOptions().setMedia(Media.PRINT));
                    page.setContent(html, new Page.SetContentOptions().setWaitUntil(WaitUntilState.NETWORKIDLE));
                    return page.pdf(new Page.PdfOptions()
                            .setFormat("A4")
                            .setPrintBackground(true)
                            .setPreferCSSPageSize(true)
                            .setMargin(new Margin().setTop("0").setRight("0").setBottom("0").setLeft("0")));
                } finally {
                    page.close();
                }
            }
        } catch (RendererUnavailableException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException("Unable to render Financial Passport with local Chromium", ex);
        }
    }

    private Browser browser() throws IOException {
        if (browser != null && browser.isConnected()) return browser;
        closeBrowser();
        BrowserType.LaunchOptions options = new BrowserType.LaunchOptions().setHeadless(true);
        if (!chromiumPath.isBlank()) {
            Path executable = Path.of(chromiumPath).toAbsolutePath().normalize();
            if (!Files.isRegularFile(executable)) {
                throw new RendererUnavailableException(null);
            }
            options.setExecutablePath(executable);
        }
        try {
            // Installation is an explicit deployment step, never a side effect of a request.
            playwright = Playwright.create(new Playwright.CreateOptions()
                    .setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")));
            browser = playwright.chromium().launch(options);
            return browser;
        } catch (RuntimeException ex) {
            closeBrowser();
            throw new RendererUnavailableException(ex);
        }
    }

    public static class RendererUnavailableException extends IllegalStateException {
        public RendererUnavailableException(Throwable cause) {
            super("Local Chromium unavailable. From backend, run .\\mvnw.cmd exec:java "
                    + "\"-Dexec.mainClass=com.microsoft.playwright.CLI\" "
                    + "\"-Dexec.args=install chromium --only-shell\" "
                    + "or configure MIZAN_CHROMIUM_PATH with a compatible executable.", cause);
        }
    }

    private Context createContext(Business business, FinancialSummary summary, LocalDateTime generatedAt)
            throws IOException {
        Context context = new Context(FRENCH);
        try (var styles = new ClassPathResource("pdf/financial-passport.css").getInputStream()) {
            context.setVariable("styles", new String(styles.readAllBytes(), StandardCharsets.UTF_8));
        }
        context.setVariable("businessName", business.getName());
        context.setVariable("businessDescription", joinDescription(business));
        context.setVariable("periodLabel", date(summary.periodStart()) + " — " + date(summary.periodEnd()));
        context.setVariable("generatedAt", GENERATED.format(generatedAt));
        context.setVariable("businessId", summary.businessId());
        context.setVariable("engineVersion", FinancialPassportGenerationService.ENGINE_VERSION);
        context.setVariable("revenue", money(summary.totalRevenueMillimes()));
        context.setVariable("expenses", money(summary.totalExpenseMillimes()));
        context.setVariable("netFlow", money(summary.netFlowMillimes()));
        context.setVariable("transactionCount", summary.transactionCount());
        context.setVariable("revenueCount", summary.revenueCount());
        context.setVariable("expenseCount", summary.expenseCount());
        context.setVariable("provenance", provenanceRows(summary));
        context.setVariable("months", monthlyRows(summary));
        context.setVariable("comparisons", comparisonRows(summary));
        context.setVariable("previousPeriod", previousPeriod(summary));
        context.setVariable("currentPeriod", currentPeriod(summary));
        context.setVariable("revenueCategories", categoryRows(summary.revenueByCategoryMillimes(), "#173A2F"));
        context.setVariable("expenseCategories", categoryRows(summary.expenseByCategoryMillimes(), "#CB8F3E"));
        return context;
    }

    private static List<ProvenanceRow> provenanceRows(FinancialSummary summary) {
        List<ProvenanceRow> rows = new ArrayList<>();
        for (Transaction.Provenance provenance : Transaction.Provenance.values()) {
            FinancialSummary.ProvenanceSummary values = summary.byProvenance().get(provenance);
            if (values == null) values = new FinancialSummary.ProvenanceSummary(0, 0, 0);
            rows.add(new ProvenanceRow(provenance == Transaction.Provenance.DECLAREE ? "DÉCLARÉE" : "JUSTIFIÉE",
                    provenance == Transaction.Provenance.JUSTIFIEE,
                    values.transactionCount(), money(values.revenueMillimes()), money(values.expenseMillimes())));
        }
        return rows;
    }

    private static List<MonthlyRow> monthlyRows(FinancialSummary summary) {
        List<FinancialSummary.MonthlySummary> source = summary.monthlySummaries();
        long max = source.stream().mapToLong(m -> Math.max(m.totalRevenueMillimes(), m.totalExpenseMillimes()))
                .max().orElse(0L);
        return source.stream().sorted(Comparator.comparing(m -> YearMonth.of(m.year(), m.month())))
                .map(m -> new MonthlyRow(MONTH.format(YearMonth.of(m.year(), m.month())),
                        money(m.totalRevenueMillimes()), money(m.totalExpenseMillimes()), money(m.netFlowMillimes()),
                        m.transactionCount(), barStyle(m.totalRevenueMillimes(), max, "#173A2F"),
                        barStyle(m.totalExpenseMillimes(), max, "#762A1C"),
                        m.netFlowMillimes() < 0 ? "negative" : "positive"))
                .toList();
    }

    private static List<ComparisonRow> comparisonRows(FinancialSummary summary) {
        FinancialSummary.PeriodComparison comparison = summary.periodComparison();
        if (comparison == null) return List.of();
        return List.of(comparisonRow("REVENUS", comparison.revenues()),
                comparisonRow("DÉPENSES", comparison.expenses()), comparisonRow("FLUX NET", comparison.netFlow()));
    }

    private static ComparisonRow comparisonRow(String label, FinancialSummary.MetricComparison metric) {
        String sign = metric.absoluteChangeMillimes() > 0 ? "+" : "";
        String percentage = metric.percentageChange() == null ? "Variation en % non définie"
                : metric.percentageChange().setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ',') + " %";
        return new ComparisonRow(label, sign + money(metric.absoluteChangeMillimes()), percentage,
                money(metric.previousMillimes()), money(metric.currentMillimes()),
                label.equals("DÉPENSES") ? "neutral"
                        : metric.direction() == FinancialSummary.Direction.DECREASE ? "decrease"
                        : metric.direction() == FinancialSummary.Direction.INCREASE ? "increase" : "unchanged");
    }

    private static List<CategoryRow> categoryRows(Map<String, Long> categories, String color) {
        long max = categories.values().stream().mapToLong(Long::longValue).max().orElse(0L);
        return categories.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed()
                        .thenComparing(Map.Entry::getKey))
                .map(entry -> new CategoryRow(categoryLabel(entry.getKey()), money(entry.getValue()),
                        barStyle(entry.getValue(), max, color)))
                .toList();
    }

    private static String categoryLabel(String category) {
        return switch (category) {
            case "SALES" -> "Ventes";
            case "SERVICES" -> "Services";
            case "OTHER_INCOME" -> "Autres revenus";
            case "STOCK_PURCHASE" -> "Achats de stock";
            case "RENT" -> "Loyer";
            case "UTILITIES" -> "Eau, électricité et services";
            case "TRANSPORT" -> "Transport";
            case "SALARIES" -> "Salaires";
            case "EQUIPMENT" -> "Équipement";
            case "TAXES_FEES" -> "Taxes et frais";
            case "OTHER_EXPENSE" -> "Autres dépenses";
            default -> category.replace('_', ' ').toLowerCase(FRENCH);
        };
    }

    private static String barStyle(long value, long max, String color) {
        int width = max <= 0 || value <= 0 ? 0 : BigDecimal.valueOf(value).multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(max), 0, RoundingMode.HALF_UP).intValue();
        return "width:" + Math.min(100, width) + "%;background:" + color;
    }

    private static String previousPeriod(FinancialSummary summary) {
        var comparison = summary.periodComparison();
        return comparison == null ? "Période précédente indisponible"
                : date(comparison.previousPeriodStart()) + " — " + date(comparison.previousPeriodEnd());
    }

    private static String currentPeriod(FinancialSummary summary) {
        var comparison = summary.periodComparison();
        LocalDate start = comparison == null ? summary.periodStart() : comparison.previousPeriodEnd().plusDays(1);
        return date(start) + " — " + date(summary.periodEnd());
    }

    private static String date(LocalDate value) {
        return value == null ? "—" : DATE.format(value);
    }

    private static String money(long millimes) {
        NumberFormat format = NumberFormat.getNumberInstance(FRENCH);
        format.setMinimumFractionDigits(3);
        format.setMaximumFractionDigits(3);
        format.setRoundingMode(RoundingMode.UNNECESSARY);
        String tnd = format.format(BigDecimal.valueOf(millimes).movePointLeft(3));
        return tnd.replace('\u202f', ' ').replace('\u00a0', ' ') + " TND";
    }

    private static String joinDescription(Business business) {
        return String.join(" · ", List.of(safe(business.getActivityType()), safe(business.getGovernorate()),
                safe(business.getDelegation())).stream().filter(s -> !s.isBlank()).toList());
    }

    private static String safe(String value) { return value == null ? "" : value; }

    @PreDestroy
    public void shutdown() {
        synchronized (browserLock) { closeBrowser(); }
    }

    private void closeBrowser() {
        if (browser != null) {
            try { browser.close(); } catch (RuntimeException ignored) { /* closing during shutdown */ }
            browser = null;
        }
        if (playwright != null) {
            try { playwright.close(); } catch (RuntimeException ignored) { /* closing during shutdown */ }
            playwright = null;
        }
    }

    private record ProvenanceRow(String label, boolean justified, long count, String revenue, String expenses) { }
    private record MonthlyRow(String label, String revenue, String expenses, String net, long count,
                              String revenueStyle, String expenseStyle, String netClass) { }
    private record ComparisonRow(String label, String change, String percentage, String previous, String current,
                                 String changeClass) { }
    private record CategoryRow(String label, String amount, String barStyle) { }
}
