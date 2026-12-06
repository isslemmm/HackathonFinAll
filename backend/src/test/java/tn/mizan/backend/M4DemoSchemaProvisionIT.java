package tn.mizan.backend;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

/** Creates only a dedicated demo schema from the supplied reference DDL; never drops data or tables. */
@EnabledIfSystemProperty(named = "mizan.demo.schema", matches = "mizan_m4_demo_[A-Za-z0-9_]+")
class M4DemoSchemaProvisionIT {
    private static final List<String> TABLES = List.of("users", "businesses", "transactions", "evidence",
            "financial_profiles", "sharing_consents");

    @Test
    void createsOrReusesOnlyACompleteIsolatedDemoSchema() throws Exception {
        String schema = System.getProperty("mizan.demo.schema");
        String adminUrl = System.getProperty("mizan.demo.admin.url");
        String ddlFile = System.getProperty("mizan.demo.ddl");
        if (adminUrl == null || !adminUrl.matches("jdbc:mariadb://[^/]+/")) {
            fail("mizan.demo.admin.url must connect to the MariaDB server without selecting a database");
        }
        if (ddlFile == null || ddlFile.isBlank()) fail("mizan.demo.ddl must point to the reference SQL file");

        try (Connection connection = DriverManager.getConnection(adminUrl,
                System.getenv().getOrDefault("DB_USER", "root"), System.getenv().getOrDefault("DB_PASSWORD", ""))) {
            int existingTables = countDemoTables(connection, schema);
            if (existingTables == TABLES.size()) {
                assertNoUnexpectedTables(connection, schema);
                System.out.println("Reusing complete isolated demo schema " + schema + "; no DDL applied.");
                return;
            }
            if (existingTables != 0) {
                fail("Refusing to change partial schema " + schema + " (" + existingTables
                        + " of 6 expected tables exist). Inspect it manually; no tables were changed.");
            }

            String referenceDdl = Files.readString(Path.of(ddlFile));
            String isolatedDdl = referenceDdl
                    .replaceFirst("(?im)^\\s*CREATE\\s+DATABASE\\s+IF\\s+NOT\\s+EXISTS\\s+mizan\\b",
                            "CREATE DATABASE IF NOT EXISTS " + schema)
                    .replaceFirst("(?im)^\\s*USE\\s+mizan\\s*;", "USE " + schema + ";");
            if (isolatedDdl.equals(referenceDdl)) fail("Could not safely retarget the reference DDL to " + schema);

            isolatedDdl = isolatedDdl.replaceAll("(?m)^\\s*--.*(?:\\R|$)", "");
            try (Statement statement = connection.createStatement()) {
                for (String sql : isolatedDdl.split(";")) {
                    if (!sql.isBlank()) statement.execute(sql);
                }
            }
            assertThat(countDemoTables(connection, schema)).as("tables created from reference DDL").isEqualTo(6);
            assertNoUnexpectedTables(connection, schema);
            System.out.println("Created isolated schema " + schema + " from the supplied DDL; the mizan database was not targeted.");
        }
    }

    private static int countDemoTables(Connection connection, String schema) throws Exception {
        String placeholders = String.join(",", java.util.Collections.nCopies(TABLES.size(), "?"));
        String sql = "select count(*) from information_schema.tables where table_schema = ? and table_name in ("
                + placeholders + ")";
        try (PreparedStatement query = connection.prepareStatement(sql)) {
            query.setString(1, schema);
            for (int i = 0; i < TABLES.size(); i++) query.setString(i + 2, TABLES.get(i));
            try (ResultSet result = query.executeQuery()) {
                result.next();
                return result.getInt(1);
            }
        }
    }

    private static void assertNoUnexpectedTables(Connection connection, String schema) throws Exception {
        try (PreparedStatement query = connection.prepareStatement(
                "select table_name from information_schema.tables where table_schema = ?")) {
            query.setString(1, schema);
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) {
                    if (!TABLES.contains(result.getString(1))) {
                        fail("Refusing demo operations: unexpected table " + result.getString(1) + " in " + schema);
                    }
                }
            }
        }
    }
}
