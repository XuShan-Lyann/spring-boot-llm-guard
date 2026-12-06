package io.github.llmguard.core.quota;

/**
 * SPI for token rate-limit quota storage (in-memory in v0.1.0, extensible to Redis etc.).
 */
public interface TokenQuotaStore {

    /**
     * Read-only pre-check to determine whether the key still has remaining quota in the current window.
     */
    QuotaStatus check(String key, long maxTokens, long windowSeconds);

    /**
     * Atomically adds consumed tokens to the key's current window and returns the updated total.
     */
    long consume(String key, long tokens, long windowSeconds);

    /**
     * Clears quota state for the specified key.
     */
    void reset(String key);
}
