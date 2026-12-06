package tn.mizan.backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tn.mizan.backend.dto.FinancialSummary;
import tn.mizan.backend.entity.Business;
import tn.mizan.backend.entity.Evidence;
import tn.mizan.backend.entity.Transaction;
import tn.mizan.backend.entity.User;
import tn.mizan.backend.repository.BusinessRepository;
import tn.mizan.backend.repository.EvidenceRepository;
import tn.mizan.backend.repository.TransactionRepository;
import tn.mizan.backend.repository.UserRepository;
import tn.mizan.backend.service.FinancialEngineService;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/** Explicit, idempotent demo data loader. It is enabled only for mizan_m4_demo_* MariaDB URLs. */
@EnabledIfSystemProperty(named = "mizan.demo.url", matches = "jdbc:mariadb://[^/]+/mizan_m4_demo_[A-Za-z0-9_]+")
@SpringBootTest
class M4DemoDataSeedIT {
    private static final LocalDate START = LocalDate.of(2025, 9, 1);
    private static final LocalDate END = LocalDate.of(2026, 4, 30);
    private static final String DEMO_EMAIL = "m4-demo@mizan.test";
    private static final String CONTROL_EMAIL = "m4-demo-control@mizan.test";
    private static final String DEMO_NAME = "MIZAN Démonstration";
    private static final String DEMO_BUSINESS = "Épicerie MIZAN Démo";
    private static final String CONTROL_NAME = "MIZAN Contrôle Isolation";
    private static final String CONTROL_BUSINESS = "Commerce témoin M4";
    private static final String SEED_MARKER = "M4-DEMO:";
    private static final String CONTROL_MARKER = "M4-CONTROL:SENTINEL";
    private static final LocalDate CONTROL_DATE = LocalDate.of(2026, 1, 15);
    private static final long CONTROL_AMOUNT = 999_999_999L;

    private static final List<SeedRow> DEMO_ROWS = rows();

    @Autowired private UserRepository users;
    @Autowired private BusinessRepository businesses;
    @Autowired private TransactionRepository transactions;
    @Autowired private EvidenceRepository evidence;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private FinancialEngineService financialEngine;

    @DynamicPropertySource
    static void isolatedMariaDb(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty("mizan.demo.url"));
        registry.add("spring.datasource.username", () -> System.getenv().getOrDefault("DB_USER", "root"));
        registry.add("spring.datasource.password", () -> System.getenv().getOrDefault("DB_PASSWORD", ""));
        registry.add("spring.datasource.driver-class-name", () -> "org.mariadb.jdbc.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MariaDBDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
    }

    @Test
    void seedsFictitiousDataOnceAndVerifiesTheFinancialEngine() throws Exception {
        SeedIds ids = transactionTemplate.execute(status -> {
            User demoUser = getOrCreateUser(DEMO_EMAIL, DEMO_NAME);
            demoUser.setPasswordHash(passwordEncoder.encode("MizanM4Demo!2026"));
            users.saveAndFlush(demoUser);
            Business demoBusiness = getOrCreateBusiness(demoUser, DEMO_BUSINESS);
            Map<String, Transaction> existing = activeSeedRows(demoBusiness.getId(), SEED_MARKER);
            for (SeedRow row : DEMO_ROWS) {
                Transaction transaction = getOrCreateTransaction(demoBusiness, row, existing);
                if (row.provenance() == Transaction.Provenance.JUSTIFIEE) ensureFictitiousEvidence(transaction, row);
            }

            User controlUser = getOrCreateUser(CONTROL_EMAIL, CONTROL_NAME);
            Business controlBusiness = getOrCreateBusiness(controlUser, CONTROL_BUSINESS);
            ensureControlTransaction(controlBusiness);

            FinancialSummary allMonths = financialEngine.calculate(demoBusiness.getId(), START, END);
            assertDemoTotals(allMonths);
            assertThat(allMonths.monthlySummaries()).containsExactly(
                    monthly(2025, 9, 480_000, 320_000, 4, 2, 2),
                    monthly(2025, 10, 550_000, 365_000, 6, 3, 3),
                    monthly(2025, 11, 570_000, 370_000, 5, 2, 3),
                    monthly(2025, 12, 600_000, 400_000, 5, 2, 3),
                    monthly(2026, 1, 640_000, 425_000, 6, 2, 4),
                    monthly(2026, 2, 710_000, 465_000, 6, 2, 4),
                    monthly(2026, 3, 800_000, 505_000, 7, 3, 4),
                    monthly(2026, 4, 860_000, 540_000, 6, 2, 4));
            assertThat(allMonths.revenueByCategoryMillimes()).containsExactlyInAnyOrderEntriesOf(Map.of(
                    "SALES", 4_260_000L, "SERVICES", 900_000L, "OTHER_INCOME", 50_000L));
            assertThat(allMonths.expenseByCategoryMillimes()).containsExactlyInAnyOrderEntriesOf(Map.of(
                    "STOCK_PURCHASE", 2_250_000L, "RENT", 800_000L, "UTILITIES", 165_000L,
                    "TRANSPORT", 50_000L, "TAXES_FEES", 15_000L, "SALARIES", 50_000L,
                    "EQUIPMENT", 60_000L));
            assertThat(allMonths.byProvenance().get(Transaction.Provenance.DECLAREE))
                    .isEqualTo(new FinancialSummary.ProvenanceSummary(29, 4_310_000, 2_590_000));
            assertThat(allMonths.byProvenance().get(Transaction.Provenance.JUSTIFIEE))
                    .isEqualTo(new FinancialSummary.ProvenanceSummary(16, 900_000, 800_000));

            FinancialSummary currentFourMonths = financialEngine.calculate(demoBusiness.getId(),
                    LocalDate.of(2026, 1, 1), END);
            FinancialSummary.PeriodComparison comparison = currentFourMonths.periodComparison();
            assertThat(comparison.previousPeriodStart()).isEqualTo(START);
            assertThat(comparison.previousPeriodEnd()).isEqualTo(LocalDate.of(2025, 12, 31));
            assertComparison(comparison.revenues(), 2_200_000, 3_010_000, 810_000, "36.82");
            assertComparison(comparison.expenses(), 1_455_000, 1_935_000, 480_000, "32.99");
            assertComparison(comparison.netFlow(), 745_000, 1_075_000, 330_000, "44.30");

            FinancialSummary control = financialEngine.calculate(controlBusiness.getId(), START, END);
            assertThat(control.totalRevenueMillimes()).isEqualTo(CONTROL_AMOUNT);
            assertThat(control.transactionCount()).isEqualTo(1);
            assertThat(allMonths.totalRevenueMillimes()).isNotEqualTo(CONTROL_AMOUNT);

            return new SeedIds(demoUser.getId(), demoBusiness.getId(), controlUser.getId(), controlBusiness.getId());
        });
        Path identifiers = Path.of("target", "m4-demo-identifiers.txt");
        Files.createDirectories(identifiers.getParent());
        Files.writeString(identifiers, "demo.email=" + DEMO_EMAIL + "\n"
                + "demo.userId=" + ids.demoUserId() + "\n"
                + "demo.businessId=" + ids.demoBusinessId() + "\n"
                + "control.email=" + CONTROL_EMAIL + "\n"
                + "control.userId=" + ids.controlUserId() + "\n"
                + "control.businessId=" + ids.controlBusinessId() + "\n"
                + "demo.transactionCount=" + DEMO_ROWS.size() + "\n", StandardCharsets.UTF_8);
        System.out.printf("M4 demo seeded/verified: userId=%d businessId=%d email=%s rows=%d%n",
                ids.demoUserId(), ids.demoBusinessId(), DEMO_EMAIL, DEMO_ROWS.size());
        System.out.printf("M4 isolation control: userId=%d businessId=%d email=%s%n",
                ids.controlUserId(), ids.controlBusinessId(), CONTROL_EMAIL);
    }

    private User getOrCreateUser(String email, String fullName) {
        return users.findByEmail(email).map(existing -> {
            if (!fullName.equals(existing.getFullName())) fail("Demo email is already used by a different account: " + email);
            return existing;
        }).orElseGet(() -> {
            User user = new User();
            user.setFullName(fullName);
            user.setEmail(email);
            user.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
            return users.saveAndFlush(user);
        });
    }

    private Business getOrCreateBusiness(User user, String name) {
        return businesses.findByUserId(user.getId()).map(existing -> {
            if (!name.equals(existing.getName())) fail("Demo account is already associated with a different business: " + user.getEmail());
            return existing;
        }).orElseGet(() -> {
            Business business = new Business();
            business.setUser(user);
            business.setName(name);
            business.setActivityType("EPICERIE");
            business.setGovernorate("ARIANA");
            business.setDelegation("ARIANA VILLE");
            business.setActivityStartYear((short) 2020);
            return businesses.saveAndFlush(business);
        });
    }

    private Map<String, Transaction> activeSeedRows(Integer businessId, String marker) {
        return transactions.findByBusinessIdAndDeletedAtIsNullOrderByTransactionDateDescIdDesc(businessId).stream()
                .filter(transaction -> transaction.getDescription() != null
                        && transaction.getDescription().startsWith(marker))
                .collect(Collectors.toMap(Transaction::getDescription, Function.identity(), (first, duplicate) -> {
                    fail("Duplicate demo marker found: " + first.getDescription());
                    return first;
                }));
    }

    private Transaction getOrCreateTransaction(Business business, SeedRow row, Map<String, Transaction> existing) {
        String description = SEED_MARKER + row.key() + " | " + row.label();
        Transaction found = existing.get(description);
        if (found != null) {
            if (!row.date().equals(found.getTransactionDate()) || row.type() != found.getType()
                    || !row.category().equals(found.getCategory()) || row.amount() != found.getAmountMillimes()
                    || row.provenance() != found.getProvenance()) {
                fail("Existing demo row differs from the fixture: " + description);
            }
            return found;
        }
        Transaction transaction = new Transaction();
        transaction.setBusiness(business);
        transaction.setType(row.type());
        transaction.setCategory(row.category());
        transaction.setAmountMillimes(row.amount());
        transaction.setTransactionDate(row.date());
        transaction.setDescription(description);
        transaction.setRawInput("Fictional M4 demo entry " + row.key());
        transaction.setInputMethod(Transaction.InputMethod.MANUAL);
        transaction.setProvenance(row.provenance());
        transaction.setValidatedAt(row.date().atTime(12, 0));
        return transactions.saveAndFlush(transaction);
    }

    private void ensureFictitiousEvidence(Transaction transaction, SeedRow row) {
        String key = "m4-demo-" + row.key().toLowerCase().replace(':', '-');
        String body = "MIZAN fictitious demo receipt\n" + row.key() + "\nDate: " + row.date()
                + "\nAmount: " + row.amount() + " millimes\nCategory: " + row.category() + "\n";
        Path evidenceDir = Path.of("target", "m4-demo-evidence").toAbsolutePath().normalize();
        Path file = evidenceDir.resolve(key + ".txt").normalize();
        if (!file.startsWith(evidenceDir)) fail("Evidence fixture path escaped the isolated target directory");
        try {
            Files.createDirectories(evidenceDir);
            if (Files.exists(file)) {
                if (!body.equals(Files.readString(file, StandardCharsets.UTF_8))) {
                    fail("Existing fictitious evidence fixture differs: " + file.getFileName());
                }
            } else {
                Files.writeString(file, body, StandardCharsets.UTF_8);
            }
            List<Evidence> existingEvidence = evidence.findByTransactionId(transaction.getId());
            String expectedPath = "target/m4-demo-evidence/" + file.getFileName();
            String expectedHash = sha256(body.getBytes(StandardCharsets.UTF_8));
            if (!existingEvidence.isEmpty()) {
                if (existingEvidence.size() != 1 || !expectedPath.equals(existingEvidence.get(0).getFilePath())
                        || !expectedHash.equals(existingEvidence.get(0).getSha256())) {
                    fail("Existing evidence metadata differs from the fictitious fixture for " + row.key());
                }
                return;
            }
            Evidence record = new Evidence();
            record.setTransaction(transaction);
            record.setFilePath(expectedPath);
            record.setMimeType("text/plain");
            record.setSha256(expectedHash);
            evidence.saveAndFlush(record);
        } catch (Exception ex) {
            throw new IllegalStateException("Could not create isolated fictitious evidence fixture", ex);
        }
    }

    private void ensureControlTransaction(Business business) {
        List<Transaction> matching = transactions.findByBusinessIdAndDeletedAtIsNullOrderByTransactionDateDescIdDesc(
                business.getId()).stream().filter(transaction -> CONTROL_MARKER.equals(transaction.getDescription())).toList();
        if (matching.size() > 1) fail("Duplicate isolation-control sentinel transactions found");
        if (matching.size() == 1) {
            Transaction existing = matching.get(0);
            if (existing.getAmountMillimes() != CONTROL_AMOUNT || existing.getType() != Transaction.Type.REVENUE
                    || !CONTROL_DATE.equals(existing.getTransactionDate())) fail("Isolation-control sentinel differs from the fixture");
            return;
        }
        Transaction sentinel = new Transaction();
        sentinel.setBusiness(business);
        sentinel.setType(Transaction.Type.REVENUE);
        sentinel.setCategory("SALES");
        sentinel.setAmountMillimes(CONTROL_AMOUNT);
        sentinel.setTransactionDate(CONTROL_DATE);
        sentinel.setDescription(CONTROL_MARKER);
        sentinel.setRawInput("Fictional isolation-only sentinel; excluded from the demo merchant");
        sentinel.setInputMethod(Transaction.InputMethod.MANUAL);
        sentinel.setProvenance(Transaction.Provenance.DECLAREE);
        sentinel.setValidatedAt(CONTROL_DATE.atTime(12, 0));
        transactions.saveAndFlush(sentinel);
    }

    private static void assertDemoTotals(FinancialSummary summary) {
        assertThat(summary.totalRevenueMillimes()).isEqualTo(5_210_000);
        assertThat(summary.totalExpenseMillimes()).isEqualTo(3_390_000);
        assertThat(summary.netFlowMillimes()).isEqualTo(1_820_000);
        assertThat(summary.transactionCount()).isEqualTo(45);
        assertThat(summary.revenueCount()).isEqualTo(18);
        assertThat(summary.expenseCount()).isEqualTo(27);
    }

    private static void assertComparison(FinancialSummary.MetricComparison comparison, long previous,
                                         long current, long change, String percentage) {
        assertThat(comparison.previousMillimes()).isEqualTo(previous);
        assertThat(comparison.currentMillimes()).isEqualTo(current);
        assertThat(comparison.absoluteChangeMillimes()).isEqualTo(change);
        assertThat(comparison.percentageChange()).isEqualByComparingTo(percentage);
        assertThat(comparison.direction()).isEqualTo(FinancialSummary.Direction.INCREASE);
    }

    private static FinancialSummary.MonthlySummary monthly(int year, int month, long revenue, long expense,
                                                           long count, long revenueCount, long expenseCount) {
        return new FinancialSummary.MonthlySummary(year, month, revenue, expense,
                Math.subtractExact(revenue, expense), count, revenueCount, expenseCount);
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static List<SeedRow> rows() {
        List<SeedRow> rows = new ArrayList<>();
        addMonth(rows, 2025, 9, 400_000, 80_000, 220_000, 100_000, 0, 0, 0, 0, 0, 0);
        addMonth(rows, 2025, 10, 460_000, 70_000, 240_000, 100_000, 20_000, 25_000, 0, 0, 0, 0);
        addMonth(rows, 2025, 11, 480_000, 90_000, 250_000, 100_000, 0, 0, 20_000, 0, 0, 0);
        addMonth(rows, 2025, 12, 500_000, 100_000, 270_000, 100_000, 0, 30_000, 0, 0, 0, 0);
        addMonth(rows, 2026, 1, 520_000, 120_000, 280_000, 100_000, 0, 30_000, 0, 15_000, 0, 0);
        addMonth(rows, 2026, 2, 580_000, 130_000, 310_000, 100_000, 0, 25_000, 30_000, 0, 0, 0);
        addMonth(rows, 2026, 3, 620_000, 150_000, 330_000, 100_000, 30_000, 25_000, 0, 0, 50_000, 0);
        addMonth(rows, 2026, 4, 700_000, 160_000, 350_000, 100_000, 0, 30_000, 0, 0, 0, 60_000);
        return List.copyOf(rows);
    }

    private static void addMonth(List<SeedRow> rows, int year, int month,
                                 long sales, long services, long stock, long rent,
                                 long otherIncome, long utilities, long transport, long taxes,
                                 long salaries, long equipment) {
        String ym = "%04d-%02d".formatted(year, month);
        LocalDate firstWeek = LocalDate.of(year, month, 4);
        add(rows, ym + ":sales", firstWeek, Transaction.Type.REVENUE, "SALES", sales,
                Transaction.Provenance.DECLAREE, "Shop sales");
        add(rows, ym + ":services", LocalDate.of(year, month, 16), Transaction.Type.REVENUE,
                "SERVICES", services, Transaction.Provenance.JUSTIFIEE, "Delivery and service receipts");
        if (otherIncome > 0) add(rows, ym + ":other-income", LocalDate.of(year, month, 24),
                Transaction.Type.REVENUE, "OTHER_INCOME", otherIncome, Transaction.Provenance.DECLAREE,
                "Miscellaneous income");
        add(rows, ym + ":stock", LocalDate.of(year, month, 8), Transaction.Type.EXPENSE,
                "STOCK_PURCHASE", stock, Transaction.Provenance.DECLAREE, "Stock replenishment");
        add(rows, ym + ":rent", LocalDate.of(year, month, 12), Transaction.Type.EXPENSE,
                "RENT", rent, Transaction.Provenance.JUSTIFIEE, "Monthly shop rent");
        if (utilities > 0) add(rows, ym + ":utilities", LocalDate.of(year, month, 21),
                Transaction.Type.EXPENSE, "UTILITIES", utilities, Transaction.Provenance.DECLAREE,
                "Electricity and water");
        if (transport > 0) add(rows, ym + ":transport", LocalDate.of(year, month, 18),
                Transaction.Type.EXPENSE, "TRANSPORT", transport, Transaction.Provenance.DECLAREE,
                "Local transport");
        if (taxes > 0) add(rows, ym + ":taxes-fees", LocalDate.of(year, month, 27),
                Transaction.Type.EXPENSE, "TAXES_FEES", taxes, Transaction.Provenance.DECLAREE,
                "Administrative fees");
        if (salaries > 0) add(rows, ym + ":salaries", LocalDate.of(year, month, 19),
                Transaction.Type.EXPENSE, "SALARIES", salaries, Transaction.Provenance.DECLAREE,
                "Part-time assistance");
        if (equipment > 0) add(rows, ym + ":equipment", LocalDate.of(year, month, 20),
                Transaction.Type.EXPENSE, "EQUIPMENT", equipment, Transaction.Provenance.DECLAREE,
                "Small shop equipment");
    }

    private static void add(List<SeedRow> rows, String key, LocalDate date, Transaction.Type type,
                            String category, long amount, Transaction.Provenance provenance, String label) {
        rows.add(new SeedRow(key, date, type, category, amount, provenance, label));
    }

    private record SeedRow(String key, LocalDate date, Transaction.Type type, String category,
                           long amount, Transaction.Provenance provenance, String label) {}

    private record SeedIds(Integer demoUserId, Integer demoBusinessId,
                           Integer controlUserId, Integer controlBusinessId) {}
}
