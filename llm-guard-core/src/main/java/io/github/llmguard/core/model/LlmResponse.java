package io.github.llmguard.core.model;

/**
 * Single underlying model response with governance metadata.
 */
public record LlmResponse(
        String content,
        String providerName,
        String model,
        TokenUsage usage,
        int failoverCount,
        long latencyMs,
        long costMicros,
        String currency
) {
    public LlmResponse(
            String content,
            String providerName,
            String model,
            TokenUsage usage,
            int failoverCount,
            long latencyMs
    ) {
        this(content, providerName, model, usage, failoverCount, latencyMs, 0L, "USD");
    }
}
