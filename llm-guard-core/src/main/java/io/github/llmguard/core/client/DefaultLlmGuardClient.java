package io.github.llmguard.core.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.llmguard.core.audit.AuditLogger;
import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.github.llmguard.core.audit.TraceIdGenerator;
import io.github.llmguard.core.config.AuditConfig;
import io.github.llmguard.core.config.ProviderConfig;
import io.github.llmguard.core.context.TokenUsageContext;
import io.github.llmguard.core.exception.AllProvidersFailedException;
import io.github.llmguard.core.exception.JsonRepairFailedException;
import io.github.llmguard.core.exception.LlmGuardException;
import io.github.llmguard.core.exception.ProviderClientException;
import io.github.llmguard.core.exception.ProviderFailure;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.github.llmguard.core.model.ChatMessage;
import io.github.llmguard.core.model.GuardedResult;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;
import io.github.llmguard.core.model.TokenUsage;
import io.github.llmguard.core.repair.JsonRepairEngine;
import io.github.llmguard.core.repair.RepairResult;
import io.github.llmguard.core.token.TokenEstimator;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Default {@link LlmGuardClient} backed by per-provider {@link RestClient} instances over JDK {@link HttpClient}.
 */
public class DefaultLlmGuardClient implements LlmGuardClient, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DefaultLlmGuardClient.class);
    private static final Pattern SENSITIVE_QUERY_PARAM = Pattern.compile(
            "(?i)([?&](?:api_key|apikey|key|token|access_token)=)[^&\\s\"'<>]+"
    );

    private final List<ProviderEntry> providers;
    private final ObjectMapper objectMapper;
    private final JsonRepairEngine jsonRepairEngine;
    private final TokenEstimator tokenEstimator;
    private final AuditLogger auditLogger;
    private final AuditConfig auditConfig;
    private final LlmGuardMetrics metrics;

    public DefaultLlmGuardClient(
            List<ProviderConfig> providerConfigs,
            ObjectMapper objectMapper,
            JsonRepairEngine jsonRepairEngine,
            TokenEstimator tokenEstimator,
            AuditLogger auditLogger,
            AuditConfig auditConfig
    ) {
        this(providerConfigs, objectMapper, jsonRepairEngine, tokenEstimator, auditLogger, auditConfig, LlmGuardMetrics.NOOP);
    }

    public DefaultLlmGuardClient(
            List<ProviderConfig> providerConfigs,
            ObjectMapper objectMapper,
            JsonRepairEngine jsonRepairEngine,
            TokenEstimator tokenEstimator,
            AuditLogger auditLogger,
            AuditConfig auditConfig,
            LlmGuardMetrics metrics
    ) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
        this.jsonRepairEngine = Objects.requireNonNull(jsonRepairEngine, "jsonRepairEngine must not be null");
        this.tokenEstimator = Objects.requireNonNull(tokenEstimator, "tokenEstimator must not be null");
        this.auditLogger = Objects.requireNonNull(auditLogger, "auditLogger must not be null");
        this.auditConfig = auditConfig == null ? AuditConfig.DEFAULT : auditConfig;
        this.metrics = metrics == null ? LlmGuardMetrics.NOOP : metrics;

        List<ProviderConfig> safeConfigs = providerConfigs == null ? List.of() : List.copyOf(providerConfigs);
        this.providers = safeConfigs.stream()
                .map(DefaultLlmGuardClient::createProviderEntry)
                .toList();
    }

    @Override
    public LlmResponse chat(LlmRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        long startNanos = System.nanoTime();
        String traceId = TraceIdGenerator.currentOrGenerate();

        CallStatus status = CallStatus.FAILED;
        String providerName = null;
        String model = null;
        TokenUsage usage = TokenUsage.ZERO;
        long costMicros = 0L;
        String currency = null;
        int failoverCount = 0;
        String errorCode = null;
        String errorMessage = null;
        String responsePreview = null;

        try {
            ProviderCallOutcome outcome = executeWithFailover(request, 0);
            LlmResponse response = outcome.response();
            status = CallStatus.SUCCESS;
            providerName = response.providerName();
            model = response.model();
            usage = response.usage();
            costMicros = response.costMicros();
            currency = response.currency();
            failoverCount = response.failoverCount();
            responsePreview = auditConfig.logPayload() ? response.content() : null;
            return response;
        } catch (ProviderClientException ex) {
            providerName = ex.getProviderName();
            errorCode = ex.getErrorCode();
            errorMessage = ex.getMessage();
            throw ex;
        } catch (AllProvidersFailedException ex) {
            failoverCount += Math.max(0, ex.getFailures().size() - 1);
            errorCode = ex.getErrorCode();
            errorMessage = ex.getMessage();
            throw ex;
        } catch (LlmGuardException ex) {
            errorCode = ex.getErrorCode();
            errorMessage = ex.getMessage();
            throw ex;
        } catch (RuntimeException ex) {
            errorCode = ex.getClass().getSimpleName();
            errorMessage = ex.getMessage();
            throw ex;
        } finally {
            long latencyMs = elapsedMillis(startNanos);
            String requestPreview = auditConfig.logPayload() ? summarizeRequest(request) : null;
            AuditRecord auditRecord = new AuditRecord(
                    traceId,
                    Instant.now(),
                    providerName,
                    model,
                    status,
                    latencyMs,
                    usage.promptTokens(),
                    usage.completionTokens(),
                    usage.totalTokens(),
                    usage.estimated(),
                    failoverCount,
                    0,
                    errorCode,
                    errorMessage,
                    requestPreview,
                    responsePreview,
                    costMicros,
                    currency
            );
            auditLogger.record(auditRecord);
            emitMetric(auditRecord);
        }
    }

    @Override
    public <T> GuardedResult<T> chatForObjectWithMeta(LlmRequest request, Class<T> targetType) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(targetType, "targetType must not be null");

        long startNanos = System.nanoTime();
        String traceId = TraceIdGenerator.currentOrGenerate();

        CallStatus status = CallStatus.FAILED;
        AtomicReference<String> providerName = new AtomicReference<>();
        AtomicReference<String> model = new AtomicReference<>();
        AtomicReference<TokenUsage> totalUsage = new AtomicReference<>(TokenUsage.ZERO);
        AtomicLong totalCostMicros = new AtomicLong(0L);
        AtomicReference<String> currency = new AtomicReference<>();
        AtomicInteger totalFailoverCount = new AtomicInteger(0);
        AtomicInteger repairAttempts = new AtomicInteger(0);
        AtomicReference<String> lastRawContent = new AtomicReference<>();
        String errorCode = null;
        String errorMessage = null;

        try {
            ProviderCallOutcome initialOutcome = executeWithFailover(request, 0);
            LlmResponse initialResponse = initialOutcome.response();
            AtomicInteger preferredProviderIndex = new AtomicInteger(initialOutcome.providerIndex());
            providerName.set(initialResponse.providerName());
            model.set(initialResponse.model());
            totalUsage.set(initialResponse.usage());
            totalCostMicros.set(initialResponse.costMicros());
            currency.set(initialResponse.currency());
            totalFailoverCount.set(initialResponse.failoverCount());
            lastRawContent.set(initialResponse.content());

            RepairResult<T> repairResult = jsonRepairEngine.parseOrRepair(
                    request,
                    initialResponse,
                    targetType,
                    repairRequest -> {
                        repairAttempts.incrementAndGet();
                        ProviderCallOutcome repairOutcome = executeWithFailover(
                                repairRequest,
                                preferredProviderIndex.get()
                        );
                        preferredProviderIndex.set(repairOutcome.providerIndex());
                        LlmResponse repairResponse = repairOutcome.response();
                        totalUsage.updateAndGet(existing -> existing.plus(repairResponse.usage()));
                        if (repairResponse.costMicros() > 0L
                                && currency.get() != null
                                && !currency.get().equalsIgnoreCase(repairResponse.currency())) {
                            log.warn("Mixed provider currencies during JSON repair: initial={}, repair={}",
                                    currency.get(), repairResponse.currency());
                        }
                        totalCostMicros.addAndGet(repairResponse.costMicros());
                        currency.set(repairResponse.currency());
                        totalFailoverCount.addAndGet(repairResponse.failoverCount());
                        providerName.set(repairResponse.providerName());
                        model.set(repairResponse.model());
                        lastRawContent.set(repairResponse.content());
                        return repairResponse;
                    }
            );

            status = CallStatus.SUCCESS;
            long latencyMs = elapsedMillis(startNanos);
            return new GuardedResult<>(
                    repairResult.data(),
                    repairResult.finalRawContent(),
                    repairResult.finalProvider(),
                    repairResult.finalModel(),
                    totalUsage.get(),
                    totalFailoverCount.get(),
                    repairResult.repairAttempts(),
                    latencyMs,
                    totalCostMicros.get(),
                    currency.get() != null ? currency.get() : "USD"
            );
        } catch (JsonRepairFailedException ex) {
            repairAttempts.set(ex.getAttempts());
            lastRawContent.set(ex.getLastRawContent());
            errorCode = ex.getErrorCode();
            errorMessage = ex.getMessage();
            throw ex;
        } catch (ProviderClientException ex) {
            providerName.set(ex.getProviderName());
            errorCode = ex.getErrorCode();
            errorMessage = ex.getMessage();
            throw ex;
        } catch (AllProvidersFailedException ex) {
            totalFailoverCount.addAndGet(Math.max(0, ex.getFailures().size() - 1));
            errorCode = ex.getErrorCode();
            errorMessage = ex.getMessage();
            throw ex;
        } catch (LlmGuardException ex) {
            errorCode = ex.getErrorCode();
            errorMessage = ex.getMessage();
            throw ex;
        } catch (RuntimeException ex) {
            errorCode = ex.getClass().getSimpleName();
            errorMessage = ex.getMessage();
            throw ex;
        } finally {
            long latencyMs = elapsedMillis(startNanos);
            TokenUsage finalUsage = totalUsage.get();
            String requestPreview = auditConfig.logPayload() ? summarizeRequest(request) : null;
            String responsePreview = auditConfig.logPayload() ? lastRawContent.get() : null;
            AuditRecord auditRecord = new AuditRecord(
                    traceId,
                    Instant.now(),
                    providerName.get(),
                    model.get(),
                    status,
                    latencyMs,
                    finalUsage.promptTokens(),
                    finalUsage.completionTokens(),
                    finalUsage.totalTokens(),
                    finalUsage.estimated(),
                    totalFailoverCount.get(),
                    repairAttempts.get(),
                    errorCode,
                    errorMessage,
                    requestPreview,
                    responsePreview,
                    totalCostMicros.get(),
                    currency.get()
            );
            auditLogger.record(auditRecord);
            emitMetric(auditRecord);
        }
    }

    private void emitMetric(AuditRecord record) {
        try {
            metrics.record(record);
        } catch (RuntimeException ignored) {
            // Metrics failures must never impact primary business flows.
        }
    }

    private ProviderCallOutcome executeWithFailover(LlmRequest request, int startIndex) {
        if (providers.isEmpty()) {
            throw new IllegalStateException("No LLM providers configured under llm.guard.providers");
        }
        int total = providers.size();
        int safeStart = Math.floorMod(startIndex, total);
        List<ProviderFailure> failures = new ArrayList<>();

        for (int offset = 0; offset < total; offset++) {
            int index = (safeStart + offset) % total;
            ProviderEntry entry = providers.get(index);
            ProviderConfig config = entry.config();
            long attemptStart = System.nanoTime();

            try {
                Map<String, Object> body = buildRequestBody(config, request);
                String rawJson = entry.restClient().post()
                        .uri("/chat/completions")
                        .body(body)
                        .retrieve()
                        .body(String.class);

                ParsedChatCompletion completion = parseChatCompletion(config, rawJson, request);
                long costMicros = config.pricing().calculateCostMicros(completion.usage());
                String currency = config.pricing().currency();
                TokenUsageContext.record(completion.usage(), costMicros, currency);
                long latencyMs = elapsedMillis(attemptStart);

                LlmResponse response = new LlmResponse(
                        completion.content(),
                        config.name(),
                        completion.model(),
                        completion.usage(),
                        offset,
                        latencyMs,
                        costMicros,
                        currency
                );
                return new ProviderCallOutcome(response, index);
            } catch (HttpClientErrorException ex) {
                int status = ex.getStatusCode().value();
                String sanitizedMsg = sanitizeSecrets(ex.getMessage(), config.apiKey());
                if (status == 429 || status == 408) {
                    failures.add(new ProviderFailure(config.name(), status, summarizeFailure(sanitizedMsg)));
                    log.warn("Provider '{}' returned HTTP {}, failing over to next provider", config.name(), status);
                    continue;
                }
                throw new ProviderClientException(
                        config.name(),
                        status,
                        "Provider '" + config.name() + "' rejected request with HTTP " + status + ": "
                                + summarizeFailure(sanitizedMsg)
                );
            } catch (HttpServerErrorException ex) {
                int status = ex.getStatusCode().value();
                String reason = summarizeFailure(sanitizeSecrets(ex.getMessage(), config.apiKey()));
                failures.add(new ProviderFailure(config.name(), status, reason));
                log.warn("Provider '{}' returned server error HTTP {}, failing over", config.name(), status);
            } catch (ResourceAccessException ex) {
                String reason = summarizeFailure(sanitizeSecrets(ex.getMessage(), config.apiKey()));
                failures.add(new ProviderFailure(config.name(), null, reason));
                log.warn("Provider '{}' network/timeout error ({}), failing over", config.name(), reason);
            } catch (RestClientException | IllegalStateException ex) {
                String reason = summarizeFailure(sanitizeSecrets(ex.getMessage(), config.apiKey()));
                failures.add(new ProviderFailure(config.name(), null, reason));
                log.warn("Provider '{}' failed ({}), failing over", config.name(), reason);
            }
        }

        throw new AllProvidersFailedException(failures);
    }

    private ParsedChatCompletion parseChatCompletion(ProviderConfig config, String rawJson, LlmRequest request) {
        if (rawJson == null || rawJson.isBlank()) {
            throw new IllegalStateException("Empty response body from provider " + config.name());
        }
        try {
            JsonNode root = objectMapper.readTree(rawJson);
            JsonNode choices = root.path("choices");
            if (!choices.isArray() || choices.isEmpty()) {
                throw new IllegalStateException("Missing choices in response from provider " + config.name());
            }
            JsonNode firstChoice = choices.get(0);
            JsonNode messageNode = firstChoice.path("message");
            String content = messageNode.path("content").asText(null);
            if (content == null) {
                throw new IllegalStateException("Missing message.content in response from provider " + config.name());
            }

            String responseModel = root.path("model").asText(null);
            if (responseModel == null || responseModel.isBlank()) {
                responseModel = config.model();
            }

            TokenUsage usage = extractUsage(config, root.get("usage"), request, content);
            return new ParsedChatCompletion(content, responseModel, usage);
        } catch (Exception ex) {
            if (ex instanceof IllegalStateException ise) {
                throw ise;
            }
            throw new IllegalStateException(
                    "Invalid JSON response from provider " + config.name() + ": "
                            + sanitizeSecrets(ex.getMessage(), config.apiKey()),
                    ex
            );
        }
    }

    private TokenUsage extractUsage(ProviderConfig config, JsonNode usageNode, LlmRequest request, String content) {
        if (usageNode == null || usageNode.isNull() || usageNode.isMissingNode()) {
            TokenUsage estimated = tokenEstimator.estimate(request, content);
            log.warn("Provider '{}' omitted usage field; falling back to estimated tokens={}",
                    config.name(), estimated.totalTokens());
            return estimated;
        }
        long promptTokens = usageNode.path("prompt_tokens").asLong(-1L);
        long completionTokens = usageNode.path("completion_tokens").asLong(-1L);
        long totalTokens = usageNode.path("total_tokens").asLong(-1L);
        if (promptTokens < 0 && completionTokens < 0 && totalTokens < 0) {
            TokenUsage estimated = tokenEstimator.estimate(request, content);
            log.warn("Provider '{}' returned empty usage metrics; falling back to estimated tokens={}",
                    config.name(), estimated.totalTokens());
            return estimated;
        }
        long safePrompt = Math.max(0L, promptTokens);
        long safeCompletion = Math.max(0L, completionTokens);
        long safeTotal = totalTokens >= 0 ? totalTokens : (safePrompt + safeCompletion);
        return new TokenUsage(safePrompt, safeCompletion, safeTotal, false);
    }

    private Map<String, Object> buildRequestBody(ProviderConfig config, LlmRequest request) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (request.extraParams() != null && !request.extraParams().isEmpty()) {
            body.putAll(request.extraParams());
        }
        body.put("model", config.model());
        List<Map<String, String>> messages = new ArrayList<>(request.messages().size());
        for (ChatMessage message : request.messages()) {
            messages.add(Map.of("role", message.role().value(), "content", message.content()));
        }
        body.put("messages", messages);
        if (request.temperature() != null) {
            body.put("temperature", request.temperature());
        }
        if (request.maxTokens() != null) {
            body.put("max_tokens", request.maxTokens());
        }
        return body;
    }

    private static ProviderEntry createProviderEntry(ProviderConfig config) {
        Duration timeout = Duration.ofMillis(config.timeoutMs());
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(timeout);
        RestClient restClient = RestClient.builder()
                .baseUrl(config.normalizedBaseUrl())
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + config.apiKey())
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
        return new ProviderEntry(config, restClient, httpClient);
    }

    @Override
    public void close() {
        for (ProviderEntry entry : providers) {
            try {
                entry.httpClient().close();
            } catch (RuntimeException ex) {
                log.debug("Failed to close HttpClient for provider '{}': {}",
                        entry.config().name(), ex.getMessage());
            }
        }
    }

    private static long elapsedMillis(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    private static String summarizeRequest(LlmRequest request) {
        if (request == null || request.messages().isEmpty()) {
            return "";
        }
        ChatMessage last = request.messages().get(request.messages().size() - 1);
        return "[messages=%d, lastRole=%s] %s"
                .formatted(request.messages().size(), last.role().value(), last.content());
    }

    private static String sanitizeSecrets(String text, String apiKey) {
        if (text == null) {
            return null;
        }
        String sanitized = text;
        if (apiKey != null && !apiKey.isEmpty()) {
            sanitized = sanitized.replace(apiKey, "***");
        }
        return SENSITIVE_QUERY_PARAM.matcher(sanitized).replaceAll("$1***");
    }

    private static String summarizeFailure(String text) {
        if (text == null || text.isBlank()) {
            return "unknown error";
        }
        String singleLine = text.replace('\n', ' ').replace('\r', ' ').trim();
        return singleLine.length() > 200 ? singleLine.substring(0, 200) + "..." : singleLine;
    }

    private record ProviderEntry(ProviderConfig config, RestClient restClient, HttpClient httpClient) {}

    private record ProviderCallOutcome(LlmResponse response, int providerIndex) {}

    private record ParsedChatCompletion(String content, String model, TokenUsage usage) {}
}
