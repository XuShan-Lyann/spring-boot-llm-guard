package io.github.llmguard.core.quota;

/**
 * Snapshot of a key's token quota status for the current time window.
 */
public record QuotaStatus(
        boolean allowed,
        long usedTokens,
        long maxTokens,
        long remainingTokens,
        long resetAfterSeconds
) {}
