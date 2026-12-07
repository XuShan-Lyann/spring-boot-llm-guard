package io.github.llmguard.core.config;

import io.github.llmguard.core.cost.PricingConfig;

/**
 * Immutable configuration for an OpenAI-compatible LLM provider node.
 */
public record ProviderConfig(
        String name,
        String baseUrl,
        String apiKey,
        String model,
        long timeoutMs,
        PricingConfig pricing
) {
    public ProviderConfig {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("provider name is required");
        }
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("provider baseUrl is required");
        }
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalArgumentException("provider apiKey is required");
        }
        if (model == null || model.isBlank()) {
            throw new IllegalArgumentException("provider model is required");
        }
        if (timeoutMs <= 0) {
            timeoutMs = 15_000L;
        }
        if (pricing == null) {
            pricing = PricingConfig.FREE;
        }
    }

    public ProviderConfig(String name, String baseUrl, String apiKey, String model, long timeoutMs) {
        this(name, baseUrl, apiKey, model, timeoutMs, PricingConfig.FREE);
    }

    /**
     * Returns baseUrl without trailing slashes so endpoint paths join cleanly.
     */
    public String normalizedBaseUrl() {
        String trimmed = baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    /**
     * Masks apiKey so credentials are never printed in logs or debug output.
     */
    @Override
    public String toString() {
        return "ProviderConfig[name=%s, baseUrl=%s, model=%s, timeoutMs=%d, pricing=%s, apiKey=***]"
                .formatted(name, baseUrl, model, timeoutMs, pricing);
    }
}
