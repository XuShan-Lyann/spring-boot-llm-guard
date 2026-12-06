package io.github.llmguard.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT,
        properties = "server.port=18089"
)
class DemoApplicationTests {

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    @SuppressWarnings("unchecked")
    void shouldVerifyAllThreeDemoEndpointsWithoutExternalApiKeys() {
        // AC-01 / AC-06: Failover demo
        ResponseEntity<Map> failoverResp = restTemplate.getForEntity("/demo/failover", Map.class);
        assertThat(failoverResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(failoverResp.getBody()).isNotNull();
        assertThat(failoverResp.getBody().get("providerName")).isEqualTo("mock-backup");
        assertThat(failoverResp.getBody().get("failoverCount")).isEqualTo(1);

        // AC-03 / AC-06: JSON repair demo
        ResponseEntity<Map> repairResp = restTemplate.getForEntity("/demo/json-repair", Map.class);
        assertThat(repairResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(repairResp.getBody()).isNotNull();
        assertThat(repairResp.getBody().get("repairAttempts")).isEqualTo(1);
        Map<String, Object> data = (Map<String, Object>) repairResp.getBody().get("data");
        assertThat(data).containsEntry("title", "Inception").containsEntry("rating", 9);
        Map<String, Object> usage = (Map<String, Object>) repairResp.getBody().get("totalUsage");
        assertThat(usage.get("totalTokens")).isEqualTo(140);

        // AC-04 / AC-06: Token rate-limit demo
        ResponseEntity<Map> firstRateLimit = restTemplate.getForEntity("/demo/rate-limit?userId=u1", Map.class);
        assertThat(firstRateLimit.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<Map> secondRateLimit = restTemplate.getForEntity("/demo/rate-limit?userId=u1", Map.class);
        assertThat(secondRateLimit.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(secondRateLimit.getBody()).containsEntry("errorCode", "QUOTA_EXCEEDED");

        ResponseEntity<Map> otherUserRateLimit = restTemplate.getForEntity("/demo/rate-limit?userId=u2", Map.class);
        assertThat(otherUserRateLimit.getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
