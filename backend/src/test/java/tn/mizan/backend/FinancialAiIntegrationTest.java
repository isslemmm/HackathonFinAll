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
            if (!mariaDb.matches("jdbc:mariadb://127\\.0\\.0\\.1:[1-9][0-9]*/mizan_integration_test")) {
                throw new IllegalArgumentException("Use a disposable loopback mizan_integration_test database");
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
    }

    @AfterAll
    static void stopStub() {
        if (stub != null) {
            stub.stop(0);
        }
    }

    @BeforeAll
    void seedAndLogin() throws Exception {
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

    private static java.util.List<Long> evidenceValues(JsonNode result, String metric) {
        return StreamSupport.stream(result.path("evidence").spliterator(), false)
                .filter(row -> metric.equals(row.path("metric").asText()))
                .map(row -> row.path("value").asLong()).toList();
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
