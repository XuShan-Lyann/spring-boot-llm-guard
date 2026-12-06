package io.github.llmguard.autoconfigure.aspect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import io.github.llmguard.core.annotation.LlmRateLimit;
import io.github.llmguard.core.audit.AuditLogger;
import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.github.llmguard.core.client.LlmGuardClient;
import io.github.llmguard.core.context.TokenUsageContext;
import io.github.llmguard.core.exception.QuotaExceededException;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;
import io.github.llmguard.core.quota.TokenQuotaStore;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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

@SpringBootTest(classes = LlmRateLimitAspectIntegrationTest.TestConfig.class)
class LlmRateLimitAspectIntegrationTest {

    private static HttpServer mockServer;
    private static final AtomicInteger httpCalls = new AtomicInteger();
    private static final List<AuditRecord> recordedAudits = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void startMockServer() throws Exception {
        mockServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        mockServer.createContext("/v1/chat/completions", exchange -> {
            httpCalls.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] payload = """
                    {
                      "id": "chatcmpl-1",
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
    }

    @Autowired
    private TestGuardedService guardedService;

    @Autowired
    private TokenQuotaStore quotaStore;

    @BeforeEach
    void resetState() {
        httpCalls.set(0);
        recordedAudits.clear();
        quotaStore.reset("u1");
        quotaStore.reset("u2");
        quotaStore.reset("anonymous");
        quotaStore.reset("outer:k1");
        quotaStore.reset("inner:k1");
        quotaStore.reset("err:u1");
    }

    @Test
    void shouldEnforcePerUserQuotaAndBlockSubsequentCallsWithoutHttpRequest() {
        LlmResponse first = guardedService.ask("u1");
        assertThat(first.usage().totalTokens()).isEqualTo(120);
        assertThat(httpCalls.get()).isEqualTo(1);
        assertThat(TokenUsageContext.isActive()).isFalse();

        // Second call for u1 must be blocked before hitting HTTP server
        assertThatThrownBy(() -> guardedService.ask("u1"))
                .isInstanceOf(QuotaExceededException.class)
                .satisfies(ex -> {
                    QuotaExceededException qex = (QuotaExceededException) ex;
                    assertThat(qex.getQuotaKey()).isEqualTo("u1");
                    assertThat(qex.getUsedTokens()).isEqualTo(120);
                    assertThat(qex.getMaxTokens()).isEqualTo(100);
                });
        assertThat(httpCalls.get()).isEqualTo(1);
        assertThat(recordedAudits.stream().map(AuditRecord::status))
                .contains(CallStatus.QUOTA_EXCEEDED);

        // Another user u2 should remain unaffected
        LlmResponse otherUser = guardedService.ask("u2");
        assertThat(otherUser.content()).isEqualTo("ok");
        assertThat(httpCalls.get()).isEqualTo(2);
    }

    @Test
    void shouldFallbackToAnonymousWhenSpelEvaluatesNullOrBlank() {
        LlmResponse resp = guardedService.ask(null);
        assertThat(resp.content()).isEqualTo("ok");
        assertThat(quotaStore.check("anonymous", 100, 60).usedTokens()).isEqualTo(120);
    }

    @Test
    void shouldAccumulateNestedRateLimitedCallsAndCleanThreadLocalOnException() {
        guardedService.outerCall("k1");
        assertThat(quotaStore.check("inner:k1", 500, 60).usedTokens()).isEqualTo(120);
        assertThat(quotaStore.check("outer:k1", 500, 60).usedTokens()).isEqualTo(240);
        assertThat(TokenUsageContext.isActive()).isFalse();

        assertThatThrownBy(() -> guardedService.callThenThrow("u1"))
                .isInstanceOf(IllegalStateException.class);
        assertThat(quotaStore.check("err:u1", 500, 60).usedTokens()).isEqualTo(120);
        assertThat(TokenUsageContext.isActive()).isFalse();
    }

    @Configuration
    @EnableAutoConfiguration
    @EnableAspectJAutoProxy
    static class TestConfig {
        @Bean
        AuditLogger testAuditLogger() {
            return recordedAudits::add;
        }

        @Bean
        TestInnerService testInnerService(LlmGuardClient client) {
            return new TestInnerService(client);
        }

        @Bean
        TestGuardedService testGuardedService(LlmGuardClient client, TestInnerService innerService) {
            return new TestGuardedService(client, innerService);
        }
    }

    static class TestInnerService {
        private final LlmGuardClient client;

        TestInnerService(LlmGuardClient client) {
            this.client = client;
        }

        @LlmRateLimit(key = "'inner:' + #id", maxTokens = 500, windowSeconds = 60)
        public LlmResponse innerCall(String id) {
            return client.chat(LlmRequest.ofUserPrompt("inner"));
        }
    }

    static class TestGuardedService {
        private final LlmGuardClient client;
        private final TestInnerService innerService;

        TestGuardedService(LlmGuardClient client, TestInnerService innerService) {
            this.client = client;
            this.innerService = innerService;
        }

        @LlmRateLimit(key = "#userId", maxTokens = 100, windowSeconds = 60)
        public LlmResponse ask(String userId) {
            return client.chat(LlmRequest.ofUserPrompt("hello"));
        }

        @LlmRateLimit(key = "'outer:' + #id", maxTokens = 500, windowSeconds = 60)
        public void outerCall(String id) {
            client.chat(LlmRequest.ofUserPrompt("outer"));
            innerService.innerCall(id);
        }

        @LlmRateLimit(key = "'err:' + #userId", maxTokens = 500, windowSeconds = 60)
        public void callThenThrow(String userId) {
            client.chat(LlmRequest.ofUserPrompt("before-error"));
            throw new IllegalStateException("downstream failure");
        }
    }
}
