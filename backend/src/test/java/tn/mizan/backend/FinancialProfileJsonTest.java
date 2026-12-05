package tn.mizan.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import tn.mizan.backend.entity.FinancialProfile;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.assertj.core.api.Assertions.assertThat;

class FinancialProfileJsonTest {
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void validatesSerializesAndDeserializesMetricsJson() throws Exception {
        FinancialProfile profile = new FinancialProfile();
        profile.setMetricsJson("{\"revenue\":1234,\"currency\":\"TND\"}");
        String persisted = profile.getMetricsJson();
        JsonNode parsed = profile.parseMetricsJson();
        String serializedAgain = objectMapper.writeValueAsString(parsed);

        assertThat(persisted).isEqualTo("{\"revenue\":1234,\"currency\":\"TND\"}");
        assertThat(objectMapper.readTree(serializedAgain)).isEqualTo(objectMapper.readTree(persisted));
        assertThrows(IllegalArgumentException.class, () -> profile.setMetricsJson("{invalid"));
        assertThrows(IllegalArgumentException.class, () -> profile.setMetricsJson(""));
    }
}
