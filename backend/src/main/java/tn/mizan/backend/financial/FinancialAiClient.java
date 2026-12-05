package tn.mizan.backend.financial;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;

@Component
public class FinancialAiClient {
    private static final Set<String> LOOPBACK = Set.of("127.0.0.1", "[::1]");
    private final RestClient client;

    public FinancialAiClient(
            @Value("${mizan.ai.base-url:http://127.0.0.1:8000}") URI baseUrl,
            @Value("${mizan.ai.timeout-seconds:70}") long timeoutSeconds
    ) {
        if (!"http".equals(baseUrl.getScheme()) || baseUrl.getHost() == null
                || !LOOPBACK.contains(baseUrl.getHost()) || baseUrl.getPort() <= 0
                || baseUrl.getRawUserInfo() != null || baseUrl.getRawQuery() != null
                || baseUrl.getRawFragment() != null || !Set.of("", "/").contains(baseUrl.getRawPath())) {
            throw new IllegalArgumentException("Financial AI URL must be a loopback HTTP origin with an explicit port");
        }
        if (timeoutSeconds < 1 || timeoutSeconds > 180) {
            throw new IllegalArgumentException("Financial AI timeout must be between 1 and 180 seconds");
        }
        var http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER)
                .proxy(HttpClient.Builder.NO_PROXY)
                .build();
        var requestFactory = new JdkClientHttpRequestFactory(http);
        requestFactory.setReadTimeout(Duration.ofSeconds(timeoutSeconds));
        client = RestClient.builder().requestFactory(requestFactory).baseUrl(baseUrl.toString()).build();
    }

    public JsonNode monitor(Object request) {
        return exchange("/internal/monitor/analyze", request, "summary", "insights");
    }

    public JsonNode advisor(Object request) {
        return exchange("/internal/advisor/ask", request, "answer", "used_evidence_refs");
    }

    private JsonNode exchange(String path, Object request, String textField, String resultField) {
        try {
            JsonNode result = client.post().uri(path).contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON).body(request).retrieve().body(JsonNode.class);
            validate(result, textField, resultField);
            return result;
        } catch (ResourceAccessException ex) {
            for (Throwable cause = ex; cause != null; cause = cause.getCause()) {
                if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                    throw new ResponseStatusException(HttpStatus.GATEWAY_TIMEOUT, "Financial analysis timed out");
                }
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Financial analysis is unavailable");
        } catch (RestClientException ex) {
            throw invalidResponse();
        }
    }

    private static void validate(JsonNode result, String textField, String resultField) {
        if (result == null || !result.isObject() || !result.path(textField).isTextual()
                || !result.path(resultField).isArray() || !result.path("limitations").isArray()
                || !result.path("evidence").isArray()) {
            throw invalidResponse();
        }
        Set<String> evidenceIds = new HashSet<>();
        for (JsonNode item : result.path("evidence")) {
            var id = item.path("evidence_id");
            if (!id.isTextual() || id.asText().isBlank() || !evidenceIds.add(id.asText())) {
                throw invalidResponse();
            }
        }
        if ("insights".equals(resultField)) {
            if (!result.path("detected_patterns").isArray()) {
                throw invalidResponse();
            }
            for (JsonNode insight : result.path(resultField)) {
                if (!insight.path("diagnosis").isTextual() || !validSource(insight.path("generation_source"))) {
                    throw invalidResponse();
                }
                validateReferences(insight.path("evidence_refs"), evidenceIds);
            }
            for (JsonNode pattern : result.path("detected_patterns")) {
                validateReferences(pattern.path("evidence_refs"), evidenceIds);
            }
        } else {
            if (!validSource(result.path("generation_source"))) {
                throw invalidResponse();
            }
            validateReferences(result.path(resultField), evidenceIds);
        }
    }

    private static boolean validSource(JsonNode value) {
        return value.isTextual() && Set.of("GROQ", "GEMINI", "DETERMINISTIC_FALLBACK").contains(value.asText());
    }

    private static void validateReferences(JsonNode references, Set<String> evidenceIds) {
        if (!references.isArray()) {
            throw invalidResponse();
        }
        for (JsonNode reference : references) {
            if (!reference.isTextual() || !evidenceIds.contains(reference.asText())) {
                throw invalidResponse();
            }
        }
    }

    private static ResponseStatusException invalidResponse() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Financial analysis returned an invalid response");
    }
}
