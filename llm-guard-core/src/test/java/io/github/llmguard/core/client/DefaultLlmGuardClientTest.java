package io.github.llmguard.core.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.llmguard.core.MockLlmHttpServer;
import io.github.llmguard.core.MockLlmHttpServer.Response;
import io.github.llmguard.core.audit.AuditLogger;
import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.github.llmguard.core.config.AuditConfig;
import io.github.llmguard.core.config.ProviderConfig;
import io.github.llmguard.core.config.RepairConfig;
import io.github.llmguard.core.cost.PricingConfig;
import io.github.llmguard.core.exception.AllProvidersFailedException;
import io.github.llmguard.core.exception.ProviderClientException;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;
import io.github.llmguard.core.repair.DefaultJsonRepairEngine;
import io.github.llmguard.core.token.SimpleTokenEstimator;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DefaultLlmGuardClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldFailoverOn429AndRecordAuditMetadata() throws Exception {
        List<AuditRecord> audits = new ArrayList<>();
        try (var primary = MockLlmHttpServer.start(req -> Response.json(429, "{\"error\":\"rate limit\"}"));
             var backup = MockLlmHttpServer.start(req -> Response.json(200,
                     MockLlmHttpServer.openAiPayload("backup-model", "hello from backup", 10, 20)))) {

            DefaultLlmGuardClient client = newClient(
                    List.of(
                            new ProviderConfig("primary", primary.baseUrl(), "sk-secret-primary", "p-model", 2000),
                            new ProviderConfig("backup", backup.baseUrl(), "sk-secret-backup", "b-model", 2000)
                    ),
                    audits::add
            );

            LlmResponse response = client.chat(LlmRequest.ofUserPrompt("ping"));
            assertThat(response.content()).isEqualTo("hello from backup");
            assertThat(response.providerName()).isEqualTo("backup");
            assertThat(response.failoverCount()).isEqualTo(1);
            assertThat(response.usage().totalTokens()).isEqualTo(30);

            assertThat(primary.callCount()).isEqualTo(1);
            assertThat(backup.callCount()).isEqualTo(1);
            assertThat(backup.requests().get(0).authorization()).isEqualTo("Bearer sk-secret-backup");

            assertThat(audits).hasSize(1);
            AuditRecord audit = audits.get(0);
            assertThat(audit.status()).isEqualTo(CallStatus.SUCCESS);
            assertThat(audit.provider()).isEqualTo("backup");
            assertThat(audit.failoverCount()).isEqualTo(1);
            assertThat(audit.totalTokens()).isEqualTo(30);
            assertThat(audit.requestPayloadPreview()).isNull();
            assertThat(audit.responsePayloadPreview()).isNull();
        }
    }

    @Test
    void shouldFailoverOnReadTimeoutAnd503() throws Exception {
        try (var slowPrimary = MockLlmHttpServer.start(req -> Response.delayed(200,
                     MockLlmHttpServer.openAiPayload("p", "late", 1, 1), 600));
             var brokenSecondary = MockLlmHttpServer.start(req -> Response.json(503, "{\"error\":\"down\"}"));
             var healthyThird = MockLlmHttpServer.start(req -> Response.json(200,
                     MockLlmHttpServer.openAiPayload("third-m", "ok", 5, 5)))) {

            DefaultLlmGuardClient client = newClient(
                    List.of(
                            new ProviderConfig("primary", slowPrimary.baseUrl(), "k1", "p", 150),
                            new ProviderConfig("secondary", brokenSecondary.baseUrl(), "k2", "s", 1000),
                            new ProviderConfig("third", healthyThird.baseUrl(), "k3", "t", 1000)
                    ),
                    rec -> {}
            );

            LlmResponse response = client.chat(LlmRequest.ofUserPrompt("hi"));
            assertThat(response.providerName()).isEqualTo("third");
            assertThat(response.failoverCount()).isEqualTo(2);
            assertThat(response.content()).isEqualTo("ok");
        }
    }

    @Test
    void shouldFastFailWithoutFailoverOn401ClientErrorAndMaskApiKey() throws Exception {
        List<AuditRecord> audits = new ArrayList<>();
        try (var primary = MockLlmHttpServer.start(req -> Response.json(401, "{\"error\":\"invalid sk-secret-key-999\"}"));
             var backup = MockLlmHttpServer.start(req -> Response.json(200,
                     MockLlmHttpServer.openAiPayload("b", "should-not-run", 1, 1)))) {

            ProviderConfig primaryConfig = new ProviderConfig("primary", primary.baseUrl(), "sk-secret-key-999", "p-model", 2000);
            assertThat(primaryConfig.toString()).doesNotContain("sk-secret-key-999");

            DefaultLlmGuardClient client = newClient(
                    List.of(
                            primaryConfig,
                            new ProviderConfig("backup", backup.baseUrl(), "sk-backup", "b-model", 2000)
                    ),
                    audits::add
            );

            assertThatThrownBy(() -> client.chat(LlmRequest.ofUserPrompt("hi")))
                    .isInstanceOf(ProviderClientException.class)
                    .satisfies(ex -> {
                        ProviderClientException pce = (ProviderClientException) ex;
                        assertThat(pce.getHttpStatus()).isEqualTo(401);
                        assertThat(pce.getProviderName()).isEqualTo("primary");
                        assertThat(pce.getMessage()).doesNotContain("sk-secret-key-999");
                    });

            assertThat(primary.callCount()).isEqualTo(1);
            assertThat(backup.callCount()).isEqualTo(0);
            assertThat(audits).hasSize(1);
            assertThat(audits.get(0).status()).isEqualTo(CallStatus.FAILED);
            assertThat(audits.get(0).provider()).isEqualTo("primary");
            assertThat(audits.get(0).errorCode()).isEqualTo("PROVIDER_CLIENT_ERROR_401");
        }
    }

    @Test
    void shouldThrowAllProvidersFailedExceptionWhenAllNodesFail() throws Exception {
        List<AuditRecord> audits = new ArrayList<>();
        try (var p1 = MockLlmHttpServer.start(req -> Response.json(429, "limit"));
             var p2 = MockLlmHttpServer.start(req -> Response.json(502, "bad gateway"))) {

            DefaultLlmGuardClient client = newClient(
                    List.of(
                            new ProviderConfig("p1", p1.baseUrl(), "k1", "m1", 2000),
                            new ProviderConfig("p2", p2.baseUrl(), "k2", "m2", 2000)
                    ),
                    audits::add
            );

            assertThatThrownBy(() -> client.chat(LlmRequest.ofUserPrompt("hello")))
                    .isInstanceOf(AllProvidersFailedException.class)
                    .satisfies(ex -> {
                        var failed = (AllProvidersFailedException) ex;
                        assertThat(failed.getFailures()).hasSize(2);
                        assertThat(failed.getFailures().get(0).providerName()).isEqualTo("p1");
                        assertThat(failed.getFailures().get(0).httpStatus()).isEqualTo(429);
                        assertThat(failed.getFailures().get(1).providerName()).isEqualTo("p2");
                        assertThat(failed.getFailures().get(1).httpStatus()).isEqualTo(502);
                    });

            assertThat(audits).hasSize(1);
            assertThat(audits.get(0).status()).isEqualTo(CallStatus.FAILED);
            assertThat(audits.get(0).failoverCount()).isEqualTo(1);
        }
    }

    @Test
    void shouldCalculateCostAndNotifyMetrics() throws Exception {
        List<AuditRecord> audits = new ArrayList<>();
        List<AuditRecord> metricRecords = new ArrayList<>();
        try (var server = MockLlmHttpServer.start(req -> Response.json(200,
                MockLlmHttpServer.openAiPayload("gpt-test", "ok", 1000, 500)))) {

            PricingConfig pricing = new PricingConfig(new BigDecimal("2.00"), new BigDecimal("4.00"), "USD");
            DefaultLlmGuardClient client = new DefaultLlmGuardClient(
                    List.of(new ProviderConfig("priced", server.baseUrl(), "k1", "gpt-test", 2000, pricing)),
                    objectMapper,
                    new DefaultJsonRepairEngine(objectMapper, RepairConfig.DEFAULT),
                    new SimpleTokenEstimator(),
                    audits::add,
                    AuditConfig.DEFAULT,
                    (LlmGuardMetrics) metricRecords::add
            );

            LlmResponse response = client.chat(LlmRequest.ofUserPrompt("hi"));
            assertThat(response.costMicros()).isEqualTo(4_000L);
            assertThat(response.currency()).isEqualTo("USD");
            assertThat(audits).hasSize(1);
            assertThat(audits.get(0).costMicros()).isEqualTo(4_000L);
            assertThat(metricRecords).hasSize(1);
            assertThat(metricRecords.get(0).costMicros()).isEqualTo(4_000L);
        }
    }

    @Test
    void shouldEstimateTokensWhenUsageMissingInResponse() throws Exception {
        try (var primary = MockLlmHttpServer.start(req -> Response.json(200,
                MockLlmHttpServer.openAiPayloadWithoutUsage("m1", "你好世界 hello")))) {

            DefaultLlmGuardClient client = newClient(
                    List.of(new ProviderConfig("p1", primary.baseUrl(), "k1", "m1", 2000)),
                    rec -> {}
            );

            LlmResponse response = client.chat(LlmRequest.ofUserPrompt("请分析这段文本"));
            assertThat(response.usage().estimated()).isTrue();
            assertThat(response.usage().totalTokens()).isGreaterThan(0);
        }
    }

    @Test
    void shouldFailWithClearMessageWhenNoProvidersConfigured() {
        DefaultLlmGuardClient client = newClient(List.of(), rec -> {});
        assertThatThrownBy(() -> client.chat(LlmRequest.ofUserPrompt("hello")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No LLM providers configured");
    }

    @Test
    void shouldCloseQuietlyAndRedactQuerySecretsOnErrors() throws Exception {
        try (var primary = MockLlmHttpServer.start(req -> Response.json(401, "{\"error\":\"unauthorized\"}"));
             DefaultLlmGuardClient client = newClient(
                     List.of(new ProviderConfig("p1", primary.baseUrl() + "?api_key=query-secret-123", "header-secret", "m1", 2000)),
                     rec -> {}
             )) {
            assertThatThrownBy(() -> client.chat(LlmRequest.ofUserPrompt("hello")))
                    .isInstanceOf(ProviderClientException.class)
                    .satisfies(ex -> {
                        assertThat(ex.getMessage()).doesNotContain("query-secret-123");
                        assertThat(ex.getMessage()).doesNotContain("header-secret");
                    });
        }
    }

    private DefaultLlmGuardClient newClient(List<ProviderConfig> configs, AuditLogger auditLogger) {
        return new DefaultLlmGuardClient(
                configs,
                objectMapper,
                new DefaultJsonRepairEngine(objectMapper, RepairConfig.DEFAULT),
                new SimpleTokenEstimator(),
                auditLogger,
                AuditConfig.DEFAULT
        );
    }
}
