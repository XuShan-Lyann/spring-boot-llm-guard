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
        long latencyMs
) {}
