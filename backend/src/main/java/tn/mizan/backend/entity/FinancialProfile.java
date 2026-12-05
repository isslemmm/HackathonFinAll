package tn.mizan.backend.entity;

import jakarta.persistence.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.core.type.TypeReference;
import java.io.IOException;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity @Table(name = "financial_profiles")
public class FinancialProfile {
    private static final ObjectMapper JSON = new ObjectMapper();
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Integer id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "business_id", nullable = false) private Business business;
    @Column(name = "period_start", nullable = false) private LocalDate periodStart;
    @Column(name = "period_end", nullable = false) private LocalDate periodEnd;
    // MariaDB exposes its JSON alias (LONGTEXT) as LONGVARCHAR through JDBC.
    // Keep the physical column declaration as JSON while binding it as text.
    @JdbcTypeCode(SqlTypes.LONGVARCHAR) @Column(name = "metrics_json", nullable = false, columnDefinition = "json") private String metricsJson;
    @Column(name = "engine_version", nullable = false, length = 20) private String engineVersion;
    @Column(name = "pdf_path", nullable = false, length = 255) private String pdfPath;
    @Column(name = "pdf_sha256", nullable = false, length = 64) private String pdfSha256;
    @Column(name = "generated_at", nullable = false) private LocalDateTime generatedAt;
    public Integer getId() { return id; }
    public Business getBusiness() { return business; }
    public void setBusiness(Business business) { this.business = business; }
    public LocalDate getPeriodStart() { return periodStart; }
    public void setPeriodStart(LocalDate periodStart) { this.periodStart = periodStart; }
    public LocalDate getPeriodEnd() { return periodEnd; }
    public void setPeriodEnd(LocalDate periodEnd) { this.periodEnd = periodEnd; }
    public String getMetricsJson() { return metricsJson; }
    public JsonNode parseMetricsJson() {
        try { return parseJson(metricsJson); }
        catch (IOException ex) { throw new IllegalStateException("Stored financial metrics are not valid JSON", ex); }
    }
    public Map<String, Object> parseMetricsMap() {
        JsonNode metrics = parseMetricsJson();
        if (!metrics.isObject()) throw new IllegalStateException("Stored financial metrics must be a JSON object");
        try { return JSON.readValue(metricsJson, new TypeReference<>() {}); }
        catch (IOException ex) { throw new IllegalStateException("Stored financial metrics are not a JSON object", ex); }
    }
    public void setMetricsJson(String metricsJson) {
        try {
            parseJson(metricsJson);
            this.metricsJson = metricsJson;
        } catch (IOException ex) {
            throw new IllegalArgumentException("metrics_json must contain valid JSON", ex);
        }
    }
    public void setMetricsFromNode(JsonNode metrics) {
        if (metrics == null) throw new IllegalArgumentException("metrics_json cannot be null");
        try { this.metricsJson = JSON.writeValueAsString(metrics); }
        catch (JsonProcessingException ex) { throw new IllegalArgumentException("Unable to serialize metrics_json", ex); }
    }
    private static JsonNode parseJson(String value) throws IOException {
        if (value == null || value.isBlank()) throw new JsonProcessingException("JSON value cannot be empty") {};
        try (JsonParser parser = JSON.createParser(value)) {
            JsonToken first = parser.nextToken();
            if (first == null) throw new JsonProcessingException("JSON value cannot be empty") {};
            JsonNode node = JSON.readTree(parser);
            if (node == null || parser.nextToken() != null)
                throw new JsonProcessingException("Expected exactly one complete JSON value") {};
            return node;
        }
    }
    public String getEngineVersion() { return engineVersion; }
    public void setEngineVersion(String engineVersion) { this.engineVersion = engineVersion; }
    public String getPdfPath() { return pdfPath; }
    public void setPdfPath(String pdfPath) { this.pdfPath = pdfPath; }
    public String getPdfSha256() { return pdfSha256; }
    public void setPdfSha256(String pdfSha256) { this.pdfSha256 = pdfSha256; }
    public LocalDateTime getGeneratedAt() { return generatedAt; }
    public void setGeneratedAt(LocalDateTime generatedAt) { this.generatedAt = generatedAt; }
}
