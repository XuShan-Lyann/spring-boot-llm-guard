package io.github.llmguard.core.audit;

import java.time.Instant;

/**
 * Structured audit record emitted once per logical LLM invocation or quota block.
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
        String responsePayloadPreview
) {}
