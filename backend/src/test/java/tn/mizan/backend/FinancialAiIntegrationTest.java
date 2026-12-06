package tn.mizan.backend;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tn.mizan.backend.financial.FinancialContextService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class FinancialAiIntegrationTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final String EXTERNAL_AI = System.getProperty("mizan.test.fastapi-url");
    private static final AtomicReference<JsonNode> LAST_REQUEST = new AtomicReference<>();
    private static final AtomicReference<String> MODE = new AtomicReference<>("ok");
    private static HttpServer stub;

    @LocalServerPort
    private int port;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordEncoder passwords;
    @Autowired
    private FinancialContextService contexts;
    @Autowired
    private tn.mizan.backend.service.FinancialEngineService financialEngine;
    @Autowired
    private org.springframework.security.oauth2.jwt.JwtEncoder jwtEncoder;
    private final HttpClient http = HttpClient.newHttpClient();
    private String token;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        if (EXTERNAL_AI != null) {
            registry.add("mizan.ai.base-url", () -> EXTERNAL_AI);
        } else {
            stub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            stub.createContext("/internal/", exchange -> {
                try (exchange) {
                    LAST_REQUEST.set(JSON.readTree(exchange.getRequestBody()));
                    boolean monitor = exchange.getRequestURI().getPath().endsWith("/analyze");
                    String result = switch (MODE.get()) {
                        case "upstream-error" -> "{\"detail\":\"private downstream detail\"}";
                        case "broken-reference" -> """
                            {"summary":"test","insights":[{"diagnosis":"test","generation_source":"GROQ",
                              "evidence_refs":["missing"]}],"detected_patterns":[],"evidence":[],"limitations":[]}
                            """;
                        default -> monitor ? """
                            {"summary":"recorded net flow","insights":[],"detected_patterns":[],"limitations":[],
                             "evidence":[{"evidence_id":"net-flow","metric":"net_flow","value":2380000}]}
                            """ : """
                            {"answer":"simulated net flow","generation_source":"DETERMINISTIC_FALLBACK","limitations":[],
                             "used_evidence_refs":["scenario-flow"],"evidence":[{"evidence_id":"scenario-flow",
                             "metric":"scenario_net_flow","value":1165000}]}
                            """;
                    };
                    byte[] bytes = result.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders("upstream-error".equals(MODE.get()) ? 422 : 200, bytes.length);
                    exchange.getResponseBody().write(bytes);
                }
            });
            stub.start();
            registry.add("mizan.ai.base-url", () -> "http://127.0.0.1:" + stub.getAddress().getPort());
        }

        String mariaDb = System.getProperty("mizan.test.mariadb-url");
        if (mariaDb != null) {
            if (!mariaDb.matches("jdbc:mariadb://127\\.0\\.0\\.1:[1-9][0-9]*/(?:mizan_integration_test|mizan_m4_demo_gateway_[A-Za-z0-9_]+)")) {
                throw new IllegalArgumentException("Use a disposable loopback integration or mizan_m4_demo_gateway_<suffix> database");
            }
            registry.add("spring.datasource.url", () -> mariaDb);
            registry.add("spring.datasource.driver-class-name", () -> "org.mariadb.jdbc.Driver");
            registry.add("spring.datasource.username", () -> System.getProperty("mizan.test.mariadb-user", "root"));
            registry.add("spring.datasource.password", () -> "");
            registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.MariaDBDialect");
            registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        } else {
            registry.add("spring.datasource.url",
                    () -> "jdbc:h2:mem:financial-ai;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE");
        }
        registry.add("mizan.storage.path", () -> "target/financial-ai-passport-storage");
    }

    @AfterAll
    static void stopStub() {
        if (stub != null) {
            stub.stop(0);
        }
    }

    @BeforeAll
    void seedAndLogin() throws Exception {
        if (System.getProperty("mizan.test.mariadb-url") == null) {
            // MariaDB JSON is LONGTEXT. H2's native JSON instead quotes JDBC strings.
            // Match the real text binding when testing persisted passport history.
            jdbc.execute("alter table financial_profiles alter column metrics_json clob");
        }
        for (int id : new int[]{101, 202}) {
            jdbc.update("insert into users (id, full_name, email, password_hash, created_at) values (?, ?, ?, ?, CURRENT_TIMESTAMP)",
                    id, "Fictional merchant " + id, "fixture" + id + "@example.test", passwords.encode("fixture-login"));
            jdbc.update("""
                insert into businesses (id, user_id, name, activity_type, governorate, activity_start_year, created_at)
                values (?, ?, ?, 'Grocery store', 'Tunis', 2020, CURRENT_TIMESTAMP)
                """, id, id, "Fictional shop " + id);
        }
        tx(1, 101, "2026-04-10", "REVENUE", "SALES", 7_900_000, false);
        tx(2, 101, "2026-04-10", "EXPENSE", "STOCK_PURCHASE", 3_300_000, false);
        tx(3, 101, "2026-04-11", "EXPENSE", "UTILITIES", 520_000, false);
        tx(4, 101, "2026-05-10", "REVENUE", "SALES", 8_100_000, false);
        tx(5, 101, "2026-05-10", "EXPENSE", "STOCK_PURCHASE", 5_000_000, false);
        tx(6, 101, "2026-05-11", "EXPENSE", "UTILITIES", 720_000, false);
        tx(7, 101, "2026-05-15", "EXPENSE", "RENT", 999_000, true);
        tx(8, 202, "2026-05-10", "REVENUE", "SALES", 999_000, false);
        tx(9, 101, "2026-06-01", "REVENUE", "SALES", 333_000, false);
        for (String path : new String[]{"fixture-a", "fixture-b"}) {
            jdbc.update("""
                insert into evidence (transaction_id, file_path, mime_type, sha256, uploaded_at)
                values (5, ?, 'application/pdf', ?, CURRENT_TIMESTAMP)
                """, path, "0".repeat(64));
        }

        var login = request("/api/auth/login", "POST",
                "{\"email\":\"fixture101@example.test\",\"password\":\"fixture-login\"}", null, null);
        assertThat(login.statusCode()).isEqualTo(200);
        token = JSON.readTree(login.body()).path("token").asText();
        assertThat(token).isNotBlank();
    }

    private void tx(int id, int business, String date, String direction, String category, long amount, boolean deleted) {
        jdbc.update("""
            insert into transactions (id, business_id, type, category, amount_millimes, currency, transaction_date,
                description, raw_input, input_method, provenance, validated_at, created_at, deleted_at)
            values (?, ?, ?, ?, ?, 'TND', ?, 'private fixture note', 'private fixture input', 'MANUAL', ?,
                CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, ?)
            """, id, business, direction, category, amount, java.sql.Date.valueOf(date),
                id == 6 ? "JUSTIFIEE" : "DECLAREE", deleted ? java.sql.Timestamp.valueOf("2026-05-16 00:00:00") : null);
    }

    @Test
    void buildsRecordedHistoryAndCountsDocumentedTransactionsOnce() {
        var context = contexts.build(101, YearMonth.of(2026, 5), 3);
        assertThat(context.current().revenueMillimes()).isEqualTo(8_100_000);
        assertThat(context.current().expensesMillimes()).isEqualTo(5_720_000);
        assertThat(context.current().expenseBreakdown()).isEqualTo(Map.of("stock_purchases", 5_000_000L, "utilities", 720_000L));
        assertThat(context.current().transactionCount()).isEqualTo(3);
        assertThat(context.current().justifiedCount()).isEqualTo(1);
        assertThat(context.current().longestRecordingGapDays()).isEqualTo(20);
        assertThat(context.current().coverage()).isEqualTo("unknown");
        assertThat(context.current().ledgerCoverage()).isEqualTo("complete");
        assertThat(context.history()).hasSize(1);
        assertThat(context.history().get(0).revenueMillimes()).isEqualTo(7_900_000);
        assertThat(context.transactions()).hasSize(6);
        var summary = financialEngine.calculate(101, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31));
        assertThat(summary.totalRevenueMillimes()).isEqualTo(context.current().revenueMillimes());
        assertThat(summary.totalExpenseMillimes()).isEqualTo(context.current().expensesMillimes());
        assertThat(summary.transactionCount()).isEqualTo(context.current().transactionCount());
        // Passport provenance labels and linked evidence measure different things.
        assertThat(summary.byProvenance().get(tn.mizan.backend.entity.Transaction.Provenance.JUSTIFIEE).transactionCount())
                .isEqualTo(1);
        assertThat(summary.byProvenance().get(tn.mizan.backend.entity.Transaction.Provenance.JUSTIFIEE).expenseMillimes())
                .isEqualTo(720_000); // The evidence-backed row is instead the 5,000,000 stock purchase.
    }

    @Test
    void defaultsToAClosedMonthAndRepresentsEmptyAndPartialPeriods() {
        LocalDate today = LocalDate.now(ZoneId.of("Africa/Tunis"));
        YearMonth month = YearMonth.from(today);
        var defaultPeriod = contexts.build(101, null, 0).current().period();
        assertThat(defaultPeriod.start()).isEqualTo(month.minusMonths(1).atDay(1));
        assertThat(defaultPeriod.end()).isEqualTo(month.minusMonths(1).atEndOfMonth());
        var partial = contexts.build(101, month, 0).current();
        assertThat(partial.period().end()).isEqualTo(today);
        assertThat(partial.coverage()).isEqualTo("partial");

        var empty = contexts.build(101, YearMonth.of(2026, 3), 2);
        assertThat(empty.current().revenueMillimes()).isZero();
        assertThat(empty.current().expensesMillimes()).isZero();
        assertThat(empty.current().transactionCount()).isZero();
        assertThat(empty.current().longestRecordingGapDays()).isEqualTo(31);
        assertThat(empty.history()).isEmpty();
        assertThat(empty.transactions()).isEmpty();
    }

    @Test
    void jwtScopesMonitorAdvisorAndExistingLedgerRoutes() throws Exception {
        var publicMonitor = request("/api/ai/monitor/analyze", "POST", "{\"month\":\"2026-05\"}", null, "202");
        assertThat(publicMonitor.statusCode()).isEqualTo(401);

        var monitor = request("/api/ai/monitor/analyze", "POST",
                "{\"month\":\"2026-05\",\"language\":\"en\",\"context\":{\"merchant\":202}}", token, "202");
        assertThat(monitor.statusCode()).as(monitor.body()).isEqualTo(200);
        JsonNode report = JSON.readTree(monitor.body());
        assertThat(evidenceValues(report, "net_flow")).contains(2_380_000L).doesNotContain(999_000L);
        if (stub != null) {
            JsonNode outbound = LAST_REQUEST.get();
            assertThat(outbound.path("context").path("current").path("period").path("start").asText())
                    .isEqualTo("2026-05-01");
            assertThat(outbound.path("context").path("current").path("justified_count").asInt()).isEqualTo(1);
            assertThat(outbound.toString()).doesNotContain("fixture101@", "private fixture", "merchant", token);
        } else {
            assertThat(report.path("summary").asText()).contains("4,080 DT", "2,380 DT");
            assertThat(report.path("limitations").toString()).contains("actual activity is unknown");
        }

        var advisor = request("/api/ai/advisor/ask", "POST", """
            {"month":"2026-05","language":"en","question":"What if sales decreased by 15%?",
             "scenario":{"target":"revenue","changePercent":-15},
             "history":[{"role":"merchant","text":"How are sales?"}]}
            """, token, "202");
        assertThat(advisor.statusCode()).as(advisor.body()).isEqualTo(200);
        assertThat(evidenceValues(JSON.readTree(advisor.body()), "scenario_net_flow")).containsExactly(1_165_000L);
        if (stub != null) {
            assertThat(LAST_REQUEST.get().path("scenario").path("change_percent").asInt()).isEqualTo(-15);
        }

        var transactions = request("/api/transactions", "GET", null, token, "202");
        assertThat(transactions.statusCode()).isEqualTo(200);
        assertThat(transactions.body()).contains("8100000").doesNotContain("999000");
    }

    @Test
    void badOptionsAreRejectedBeforeCallingAi() throws Exception {
        var invalid = request("/api/ai/advisor/ask", "POST",
                "{\"month\":\"2026-05\",\"question\":\"Adjust rent\",\"scenario\":{\"target\":\"expense_category\",\"changeMillimes\":1000}}",
                token, null);
        assertThat(invalid.statusCode()).isEqualTo(400);
        var tooMuchHistory = request("/api/ai/monitor/analyze", "POST", "{\"historyMonths\":25}", token, null);
        assertThat(tooMuchHistory.statusCode()).isEqualTo(400);
    }

    @Test
    void invalidUpstreamResponsesBecomeSanitizedBadGateway() throws Exception {
        assumeTrue(stub != null);
        try {
            for (String mode : new String[]{"upstream-error", "broken-reference"}) {
                MODE.set(mode);
                var result = request("/api/ai/monitor/analyze", "POST", "{\"month\":\"2026-05\"}", token, null);
                assertThat(result.statusCode()).isEqualTo(502);
                assertThat(result.body()).doesNotContain("private downstream detail", token);
            }
        } finally {
            MODE.set("ok");
        }
    }

    @Test
    void registersAuthenticatesRecordsAndDownloadsOnlyTheOwnersRealPassport() throws Exception {
        // Deliberately offset the identity sequences: a JWT subject is a user ID.
        jdbc.update("insert into users (full_name,email,password_hash,created_at) values ('Fictional spacer','spacer@example.test',?,CURRENT_TIMESTAMP)",
                passwords.encode("fixture-spacer"));
        String registration = """
            {"fullName":"Fictional integration merchant","email":"workflow@example.test","password":"fixture-workflow",
             "businessName":"Fictional workflow shop","activityType":"Grocery store","governorate":"Tunis","activityStartYear":2020}
            """;
        var registered = request("/api/auth/register", "POST", registration, null, null);
        assertThat(registered.statusCode()).as(registered.body()).isEqualTo(201);
        var merchant = JSON.readTree(registered.body());
        assertThat(merchant.path("userId").asInt()).isNotEqualTo(merchant.path("businessId").asInt());
        assertThat(request("/api/auth/register", "POST", registration, null, null).statusCode()).isEqualTo(409);
        assertThat(request("/api/auth/login", "POST",
                "{\"email\":\"workflow@example.test\",\"password\":\"wrong-password\"}", null, null).statusCode()).isEqualTo(401);
        var login = request("/api/auth/login", "POST",
                "{\"email\":\"workflow@example.test\",\"password\":\"fixture-workflow\"}", null, null);
        assertThat(login.statusCode()).isEqualTo(200);
        String ownToken = JSON.readTree(login.body()).path("token").asText();
        for (String tx : new String[]{
                "{\"type\":\"REVENUE\",\"amountMillimes\":12345,\"category\":\"SALES\",\"transactionDate\":\"2026-05-01\"}",
                "{\"type\":\"EXPENSE\",\"amountMillimes\":2345,\"category\":\"RENT\",\"transactionDate\":\"2026-05-31\"}"}) {
            assertThat(request("/api/transactions", "POST", tx, ownToken, "101").statusCode()).isEqualTo(201);
        }
        var rows = request("/api/transactions", "GET", null, ownToken, "101");
        assertThat(rows.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(rows.body())).hasSize(2);
        var dashboard = request("/api/dashboard", "GET", null, ownToken, "101");
        assertThat(dashboard.statusCode()).isEqualTo(200);
        var totals = JSON.readTree(dashboard.body());
        assertThat(totals.path("totalRevenusMillimes").asLong()).isEqualTo(12345);
        assertThat(totals.path("totalDepensesMillimes").asLong()).isEqualTo(2345);
        assertThat(totals.path("fluxNetMillimes").asLong()).isEqualTo(10000);
        String passportInput = "{\"periodStart\":\"2026-05-01\",\"periodEnd\":\"2026-05-31\",\"businessId\":101}";
        var passport = request("/api/financial-passports", "POST", passportInput, ownToken, "101");
        assertThat(passport.statusCode()).as(passport.body()).isEqualTo(201);
        var generated = JSON.readTree(passport.body());
        assertThat(generated.path("metrics").path("businessId").asInt()).isEqualTo(merchant.path("businessId").asInt());
        assertThat(generated.path("metrics").path("totalRevenueMillimes").asLong()).isEqualTo(12345);
        assertThat(generated.path("metrics").path("netFlowMillimes").asLong()).isEqualTo(10000);
        String download = generated.path("downloadUrl").asText();
        var pdf = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + download))
                .header("Authorization", "Bearer " + ownToken).build(), HttpResponse.BodyHandlers.ofByteArray());
        assertThat(pdf.statusCode()).isEqualTo(200);
        assertThat(pdf.headers().firstValue("Content-Type")).contains("application/pdf");
        assertThat(pdf.headers().firstValue("Content-Disposition").orElseThrow()).contains("attachment", ".pdf");
        assertThat(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(pdf.body())))
                .isEqualTo(generated.path("pdfSha256").asText());
        try (var document = org.apache.pdfbox.Loader.loadPDF(pdf.body())) {
            assertThat(document.getNumberOfPages()).isEqualTo(4);
            assertThat(new org.apache.pdfbox.text.PDFTextStripper().getText(document))
                    .contains("Fictional workflow shop", "12,345 TND", "2,345 TND", "10,000 TND")
                    .doesNotContain("Fictional shop 101", "8 100,000 TND");
        }
        var history = request("/api/financial-passports", "GET", null, ownToken, null);
        assertThat(history.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(history.body())).hasSize(1);
        assertThat(request(download, "GET", null, token, null).statusCode()).isEqualTo(404);
        for (String path : new String[]{"/api/transactions", "/api/dashboard", "/api/financial-passports", download}) {
            assertThat(request(path, "GET", null, null, "101").statusCode()).isEqualTo(401);
            assertThat(request(path, "GET", null, "not-a-jwt", "101").statusCode()).isEqualTo(401);
        }
    }

    @Test
    void expiredWrongIssuerAndInvalidSubjectTokensCannotSelectFinancialData() throws Exception {
        var now = java.time.Instant.now();
        for (var claims : new org.springframework.security.oauth2.jwt.JwtClaimsSet[]{
                org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("mizan-api").subject("101")
                        .issuedAt(now.minusSeconds(7200)).expiresAt(now.minusSeconds(3600)).build(),
                org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("other-issuer").subject("101")
                        .issuedAt(now).expiresAt(now.plusSeconds(3600)).build(),
                org.springframework.security.oauth2.jwt.JwtClaimsSet.builder().issuer("mizan-api").subject("invalid")
                        .issuedAt(now).expiresAt(now.plusSeconds(3600)).build()}) {
            String invalid = jwtEncoder.encode(org.springframework.security.oauth2.jwt.JwtEncoderParameters.from(
                    org.springframework.security.oauth2.jwt.JwsHeader.with(org.springframework.security.oauth2.jose.jws.MacAlgorithm.HS256).build(),
                    claims)).getTokenValue();
            assertThat(request("/api/financial-passports", "GET", null, invalid, null).statusCode()).isEqualTo(401);
            assertThat(request("/api/ai/monitor/analyze", "POST", "{}", invalid, null).statusCode()).isEqualTo(401);
            assertThat(request("/api/ai/advisor/ask", "POST", "{\"question\":\"How are sales?\"}", invalid, null).statusCode()).isEqualTo(401);
        }
    }

    private static java.util.List<Long> evidenceValues(JsonNode result, String metric) {
        return StreamSupport.stream(result.path("evidence").spliterator(), false)
                .filter(row -> metric.equals(row.path("metric").asText()))
                .map(row -> row.path("value").asLong()).toList();
    }

    @Test
    void forwardsOptionalConversationClaimsSeparatelyFromTheMerchantLedger() throws Exception {
        String body = """
            {"month":"2026-05","language":"fr","question":"Je prevois recevoir 1000 DT cette semaine.",
             "history":[{"role":"advisor","text":"Quels paiements et encaissements attendez-vous cette semaine ?"}],
             "conversationState":{"baseline_start":"2026-05-01","baseline_end":"2026-05-31",
               "topic":"cashflow","focus":"expected_payments","awaiting":"expected_flows","notes":[],
               "forecast_horizon":"this_week","facts":[{"key":"expected_payments","value":800000,
                 "provenance":"USER_ASSUMPTION","horizon":"this_week","timing":"unknown",
                 "source_text":"Paiement prevu de 800 DT.","declared_on":"%s"}]}}
            """.formatted(LocalDate.now(ZoneId.of("Africa/Tunis")));
        var response = request("/api/ai/advisor/ask", "POST", body, token, "202");
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        if (stub != null) {
            var outbound = LAST_REQUEST.get();
            assertThat(outbound.path("conversation_state").path("baseline_start").asText()).isEqualTo("2026-05-01");
            assertThat(outbound.path("conversation_state").path("facts").get(0).path("value").asLong()).isEqualTo(800000);
            assertThat(outbound.path("context").path("current").path("revenue_millimes").asLong()).isEqualTo(8100000);
            assertThat(outbound.path("context").path("current").path("expenses_millimes").asLong()).isEqualTo(5720000);
        } else {
            assertThat(evidenceValues(JSON.readTree(response.body()), "expected_net_movement")).containsExactly(200000L);
        }
        assertThat(contexts.build(101, YearMonth.of(2026, 5), 0).current().revenueMillimes()).isEqualTo(8100000);
        assertThat(request("/api/ai/advisor/ask", "POST", body.replace("USER_ASSUMPTION", "OBSERVED_FACT"), token, null).statusCode()).isEqualTo(400);
        var inconsistent = request("/api/ai/advisor/ask", "POST", body.replace("USER_ASSUMPTION", "UNKNOWN"), token, null);
        assertThat(inconsistent.statusCode()).isEqualTo(400);
        assertThat(inconsistent.body()).doesNotContain("800000", "Paiement prevu", "source_text");
        assertThat(request("/api/ai/advisor/ask", "POST", body.replace("800000", "1000000000000001"), token, null).statusCode()).isEqualTo(400);
    }

    private HttpResponse<String> request(String path, String method, String body, String bearer, String merchant)
            throws IOException, InterruptedException {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
        if (body == null) {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        if (merchant != null) {
            builder.header("X-Merchant-Id", merchant);
        }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
