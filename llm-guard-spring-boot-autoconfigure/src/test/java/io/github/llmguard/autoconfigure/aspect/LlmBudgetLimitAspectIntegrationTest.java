package io.github.llmguard.autoconfigure.aspect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.llmguard.core.annotation.LlmBudgetLimit;
import io.github.llmguard.core.client.LlmGuardClient;
import io.github.llmguard.core.context.TokenUsageContext;
import io.github.llmguard.core.exception.BudgetExceededException;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;
import io.github.llmguard.core.quota.BudgetQuotaStore;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(classes = LlmBudgetLimitAspectIntegrationTest.TestConfig.class)
class LlmBudgetLimitAspectIntegrationTest {

    private static HttpServer mockServer;
    private static final AtomicInteger httpCalls = new AtomicInteger();

    @BeforeAll
    static void startMockServer() throws Exception {
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/v1/chat/completions", exchange -> {
            httpCalls.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] payload = """
                    {
                      "id": "chatcmpl-budget",
                      "model": "test-model",
                      "choices": [{"index": 0, "message": {"role": "assistant", "content": "ok"}}],
                      "usage": {"prompt_tokens": 40, "completion_tokens": 80, "total_tokens": 120}
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, payload.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(payload);
            }
        });
        mockServer.start();
    }

    @AfterAll
    static void stopMockServer() {
        if (mockServer != null) {
            mockServer.stop(0);
        }
    }

    @DynamicPropertySource
    static void registerProps(DynamicPropertyRegistry registry) {
        registry.add("llm.guard.providers[0].name", () -> "mock");
        registry.add("llm.guard.providers[0].base-url",
                () -> "http://127.0.0.1:" + mockServer.getAddress().getPort() + "/v1");
        registry.add("llm.guard.providers[0].api-key", () -> "test-key");
        registry.add("llm.guard.providers[0].model", () -> "test-model");
        registry.add("llm.guard.providers[0].pricing.input-cost-per-million", () -> "500.0");
        registry.add("llm.guard.providers[0].pricing.output-cost-per-million", () -> "1000.0");
        registry.add("llm.guard.providers[0].pricing.currency", () -> "USD");
    }

    @Autowired
    private TestBudgetService budgetService;

    @Autowired
    private BudgetQuotaStore budgetQuotaStore;

    @Autowired
    private MeterRegistry meterRegistry;

    @BeforeEach
    void resetState() {
        httpCalls.set(0);
        budgetQuotaStore.reset("u1", "USD");
        budgetQuotaStore.reset("u2", "USD");
    }

    @Test
    void shouldEnforceMonetaryBudgetAndRecordMicrometerMetrics() {
        // 40 * 500 + 80 * 1000 = 100_000 micros ($0.10), limit is $0.08 (80_000 micros)
        LlmResponse first = budgetService.askWithBudget("u1");
        assertThat(first.costMicros()).isEqualTo(100_000L);
        assertThat(first.currency()).isEqualTo("USD");
        assertThat(httpCalls.get()).isEqualTo(1);
        assertThat(TokenUsageContext.isActive()).isFalse();

        // Second call for u1 must be blocked before hitting HTTP server
        assertThatThrownBy(() -> budgetService.askWithBudget("u1"))
                .isInstanceOf(BudgetExceededException.class)
                .satisfies(ex -> {
                    BudgetExceededException bex = (BudgetExceededException) ex;
                    assertThat(bex.getBudgetKey()).isEqualTo("u1");
                    assertThat(bex.getUsedMicros()).isEqualTo(100_000L);
                    assertThat(bex.getMaxMicros()).isEqualTo(80_000L);
                    assertThat(bex.getUsedAmount()).isEqualByComparingTo("0.100000");
                    assertThat(bex.getMaxAmount()).isEqualByComparingTo("0.080000");
                    assertThat(bex.getCurrency()).isEqualTo("USD");
                });
        assertThat(httpCalls.get()).isEqualTo(1);

        // Another user u2 remains unaffected
        LlmResponse other = budgetService.askWithBudget("u2");
        assertThat(other.content()).isEqualTo("ok");
        assertThat(httpCalls.get()).isEqualTo(2);

        assertThat(meterRegistry.get("llm.guard.cost.micros").counter().count()).isGreaterThanOrEqualTo(200_000.0);
        assertThat(meterRegistry.get("llm.guard.blocks").tag("reason", "budget_exceeded").counter().count())
                .isGreaterThanOrEqualTo(1.0);
    }

    @Configuration
    @EnableAutoConfiguration
    @EnableAspectJAutoProxy
    static class TestConfig {
        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        TestBudgetService testBudgetService(LlmGuardClient client) {
            return new TestBudgetService(client);
        }
    }

    static class TestBudgetService {
        private final LlmGuardClient client;

        TestBudgetService(LlmGuardClient client) {
            this.client = client;
        }

        @LlmBudgetLimit(key = "#userId", maxBudget = 0.08, currency = "USD", windowSeconds = 60)
        public LlmResponse askWithBudget(String userId) {
            return client.chat(LlmRequest.ofUserPrompt("hello"));
        }
    }
}
