package io.github.llmguard.core.audit;

import java.time.Instant;

/**
 * Structured audit record emitted once per logical LLM invocation or quota/budget block.
 */
public record AuditRecord(
        String traceId,
        Instant timestamp,
        String provider,
        String model,
        CallStatus status,
        long latencyMs,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        boolean tokenEstimated,
        int failoverCount,
        int repairAttempts,
        String errorCode,
        String errorMessage,
        String requestPayloadPreview,
        String responsePayloadPreview,
        long costMicros,
        String currency
) {
    public AuditRecord(
            String traceId,
            Instant timestamp,
            String provider,
            String model,
            CallStatus status,
            long latencyMs,
            long promptTokens,
            long completionTokens,
            long totalTokens,
            boolean tokenEstimated,
            int failoverCount,
            int repairAttempts,
            String errorCode,
            String errorMessage,
            String requestPayloadPreview,
            String responsePayloadPreview
    ) {
        this(
                traceId,
                timestamp,
                provider,
                model,
                status,
                latencyMs,
                promptTokens,
                completionTokens,
                totalTokens,
                tokenEstimated,
                failoverCount,
                repairAttempts,
                errorCode,
                errorMessage,
                requestPayloadPreview,
                responsePayloadPreview,
                0L,
                null
        );
    }
}
