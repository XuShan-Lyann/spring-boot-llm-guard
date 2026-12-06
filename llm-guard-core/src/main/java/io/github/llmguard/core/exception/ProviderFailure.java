package io.github.llmguard.core.exception;

/**
 * Summary of a single provider attempt failure during failover.
 */
public record ProviderFailure(String providerName, Integer httpStatus, String reason) {}
