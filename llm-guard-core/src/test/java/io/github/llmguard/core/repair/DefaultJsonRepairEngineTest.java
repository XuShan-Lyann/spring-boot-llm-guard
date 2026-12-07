package io.github.llmguard.core.repair;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.llmguard.core.MockLlmHttpServer;
import io.github.llmguard.core.MockLlmHttpServer.Response;
import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.github.llmguard.core.config.AuditConfig;
import io.github.llmguard.core.config.ProviderConfig;
import io.github.llmguard.core.config.RepairConfig;
import io.github.llmguard.core.client.DefaultLlmGuardClient;
import io.github.llmguard.core.exception.JsonRepairFailedException;
import io.github.llmguard.core.model.GuardedResult;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.token.SimpleTokenEstimator;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class DefaultJsonRepairEngineTest {

    public record UserProfile(String name, int age) {}

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void shouldSanitizeMarkdownAndExtraProseWithoutMutatingHostMapper() {
        DefaultJsonRepairEngine engine = new DefaultJsonRepairEngine(objectMapper, RepairConfig.DEFAULT);
        String raw = """
                Sure, here is the JSON result:
                ```json
                {"name": "Alice", "age": 30, "extraIgnored": true}
                ```
                Let me know if you need anything else.""";

        assertThat(engine.sanitize(raw)).isEqualTo("{\"name\": \"Alice\", \"age\": 30, \"extraIgnored\": true}");
    }

    @Test
    void shouldRepairDirtyJsonEndToEndAndAccumulateTokens() throws Exception {
        List<AuditRecord> audits = new ArrayList<>();
        try (var server = MockLlmHttpServer.start(req -> {
            if (req.callNumber() == 1) {
                return Response.json(200, MockLlmHttpServer.openAiPayload(
                        "mock-m",
                        "Here you go:\n```json\n{\"name\": \"Bob\", \"age\": 28\n```",
                        20, 15
                ));
            }
            assertThat(req.body()).contains("Expected JSON fields");
            assertThat(req.body()).contains("name: String");
            assertThat(req.body()).contains("age: int");
            return Response.json(200, MockLlmHttpServer.openAiPayload(
                    "mock-m",
                    "{\"name\": \"Bob\", \"age\": 28, \"unknownField\": \"ignored\"}",
                    40, 10
            ));
        })) {
            DefaultLlmGuardClient client = new DefaultLlmGuardClient(
                    List.of(new ProviderConfig("mock", server.baseUrl(), "k1", "mock-m", 2000)),
                    objectMapper,
                    new DefaultJsonRepairEngine(objectMapper, new RepairConfig(true, 2)),
                    new SimpleTokenEstimator(),
                    audits::add,
                    AuditConfig.DEFAULT
            );

            GuardedResult<UserProfile> result = client.chatForObjectWithMeta(
                    LlmRequest.of("Return JSON", "Profile for Bob"),
                    UserProfile.class
            );

            assertThat(result.data()).isEqualTo(new UserProfile("Bob", 28));
            assertThat(result.repairAttempts()).isEqualTo(1);
            assertThat(result.totalUsage().promptTokens()).isEqualTo(60);
            assertThat(result.totalUsage().completionTokens()).isEqualTo(25);
            assertThat(result.totalUsage().totalTokens()).isEqualTo(85);
            assertThat(server.callCount()).isEqualTo(2);

            assertThat(audits).hasSize(1);
            assertThat(audits.get(0).status()).isEqualTo(CallStatus.SUCCESS);
            assertThat(audits.get(0).repairAttempts()).isEqualTo(1);
            assertThat(audits.get(0).totalTokens()).isEqualTo(85);
        }
    }

    @Test
    void shouldRouteRepairRequestToSuccessfulBackupProvider() throws Exception {
        try (var primary = MockLlmHttpServer.start(req -> Response.json(429, "limit"));
             var backup = MockLlmHttpServer.start(req -> {
                 if (req.callNumber() == 1) {
                     return Response.json(200, MockLlmHttpServer.openAiPayload("b-model", "{bad json", 10, 5));
                 }
                 return Response.json(200, MockLlmHttpServer.openAiPayload("b-model", "{\"name\":\"Eva\",\"age\":22}", 20, 10));
             })) {

            DefaultLlmGuardClient client = new DefaultLlmGuardClient(
                    List.of(
                            new ProviderConfig("primary", primary.baseUrl(), "k1", "p-model", 2000),
                            new ProviderConfig("backup", backup.baseUrl(), "k2", "b-model", 2000)
                    ),
                    objectMapper,
                    new DefaultJsonRepairEngine(objectMapper, new RepairConfig(true, 2)),
                    new SimpleTokenEstimator(),
                    rec -> {},
                    AuditConfig.DEFAULT
            );

            GuardedResult<UserProfile> result = client.chatForObjectWithMeta(
                    LlmRequest.ofUserPrompt("profile"),
                    UserProfile.class
            );

            assertThat(result.data()).isEqualTo(new UserProfile("Eva", 22));
            assertThat(result.providerName()).isEqualTo("backup");
            assertThat(result.failoverCount()).isEqualTo(1);
            assertThat(result.repairAttempts()).isEqualTo(1);
            assertThat(primary.callCount()).isEqualTo(1);
            assertThat(backup.callCount()).isEqualTo(2);
        }
    }

    @Test
    void shouldThrowJsonRepairFailedExceptionWhenRetriesExhausted() throws Exception {
        try (var server = MockLlmHttpServer.start(req ->
                Response.json(200, MockLlmHttpServer.openAiPayload("m", "not-json-at-all", 10, 10)))) {

            DefaultLlmGuardClient client = new DefaultLlmGuardClient(
                    List.of(new ProviderConfig("mock", server.baseUrl(), "k1", "m", 2000)),
                    objectMapper,
                    new DefaultJsonRepairEngine(objectMapper, new RepairConfig(true, 2)),
                    new SimpleTokenEstimator(),
                    rec -> {},
                    AuditConfig.DEFAULT
            );

            assertThatThrownBy(() -> client.chatForObject(LlmRequest.ofUserPrompt("profile"), UserProfile.class))
                    .isInstanceOf(JsonRepairFailedException.class)
                    .satisfies(ex -> {
                        var repairFailed = (JsonRepairFailedException) ex;
                        assertThat(repairFailed.getAttempts()).isEqualTo(2);
                        assertThat(repairFailed.getLastRawContent()).isEqualTo("not-json-at-all");
                    });

            assertThat(server.callCount()).isEqualTo(3);
        }
    }

    @Test
    void shouldRepairMissingRequiredRecordFieldWhenStrictEnabledAndAllowWhenDisabled() throws Exception {
        try (var server = MockLlmHttpServer.start(req -> {
            if (req.callNumber() == 1) {
                return Response.json(200, MockLlmHttpServer.openAiPayload("m", "{\"age\": 25}", 10, 5));
            }
            return Response.json(200, MockLlmHttpServer.openAiPayload("m", "{\"name\":\"Clara\",\"age\":25}", 20, 10));
        })) {
            DefaultLlmGuardClient strictClient = new DefaultLlmGuardClient(
                    List.of(new ProviderConfig("mock", server.baseUrl(), "k1", "m", 2000)),
                    objectMapper,
                    new DefaultJsonRepairEngine(objectMapper, new RepairConfig(true, 2, true)),
                    new SimpleTokenEstimator(),
                    rec -> {},
                    AuditConfig.DEFAULT
            );

            GuardedResult<UserProfile> strictResult = strictClient.chatForObjectWithMeta(
                    LlmRequest.ofUserPrompt("profile"),
                    UserProfile.class
            );
            assertThat(strictResult.data()).isEqualTo(new UserProfile("Clara", 25));
            assertThat(strictResult.repairAttempts()).isEqualTo(1);
        }

        try (var server = MockLlmHttpServer.start(req ->
                Response.json(200, MockLlmHttpServer.openAiPayload("m", "{\"age\": 25}", 10, 5)))) {
            DefaultLlmGuardClient relaxedClient = new DefaultLlmGuardClient(
                    List.of(new ProviderConfig("mock", server.baseUrl(), "k1", "m", 2000)),
                    objectMapper,
                    new DefaultJsonRepairEngine(objectMapper, new RepairConfig(true, 2, false)),
                    new SimpleTokenEstimator(),
                    rec -> {},
                    AuditConfig.DEFAULT
            );

            GuardedResult<UserProfile> relaxedResult = relaxedClient.chatForObjectWithMeta(
                    LlmRequest.ofUserPrompt("profile"),
                    UserProfile.class
            );
            assertThat(relaxedResult.data()).isEqualTo(new UserProfile(null, 25));
            assertThat(relaxedResult.repairAttempts()).isZero();
        }
    }

    @Test
    void shouldPreferJsonFenceWhenMultipleMarkdownBlocksPresent() {
        DefaultJsonRepairEngine engine = new DefaultJsonRepairEngine(objectMapper, RepairConfig.DEFAULT);
        String multiBlock = """
                First let's look at an unrelated snippet:
                ```text
                note: ignore this block
                ```
                Now here is the result:
                ```json
                {"name": "Diana", "age": 31}
                ```
                And a trailing note:
                ```bash
                echo done
                ```""";
        assertThat(engine.sanitize(multiBlock)).isEqualTo("{\"name\": \"Diana\", \"age\": 31}");
    }
}
