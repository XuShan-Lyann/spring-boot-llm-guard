package io.github.llmguard.core.model;

/**
 * Complete result of a strongly-typed structured call including governance metadata.
 */
public record GuardedResult<T>(
        T data,
        String rawContent,
        String providerName,
        String model,
        TokenUsage totalUsage,
        int failoverCount,
        int repairAttempts,
        long latencyMs,
        long costMicros,
        String currency
) {
    public GuardedResult(
            T data,
            String rawContent,
            String providerName,
            String model,
            TokenUsage totalUsage,
            int failoverCount,
            int repairAttempts,
            long latencyMs
    ) {
        this(data, rawContent, providerName, model, totalUsage, failoverCount, repairAttempts, latencyMs, 0L, "USD");
    }
}
