package io.github.llmguard.core.repair;

import io.github.llmguard.core.model.TokenUsage;

/**
 * Result of structured parsing and optional self-repair rounds.
 */
public record RepairResult<T>(
        T data,
        String finalRawContent,
        int repairAttempts,
        TokenUsage extraUsage,
        int extraFailoverCount,
        String finalProvider,
        String finalModel,
        long extraCostMicros,
        String currency
) {
    public RepairResult(
            T data,
            String finalRawContent,
            int repairAttempts,
            TokenUsage extraUsage,
            int extraFailoverCount,
            String finalProvider,
            String finalModel
    ) {
        this(data, finalRawContent, repairAttempts, extraUsage, extraFailoverCount, finalProvider, finalModel, 0L, "USD");
    }
}
