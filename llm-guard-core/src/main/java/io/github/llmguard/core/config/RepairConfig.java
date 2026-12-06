package io.github.llmguard.core.config;

/**
 * Immutable configuration for structured JSON self-repair.
 */
public record RepairConfig(boolean enabled, int maxRetries) {

    public static final RepairConfig DEFAULT = new RepairConfig(true, 2);

    public RepairConfig {
        if (maxRetries < 0) {
            throw new IllegalArgumentException("maxRetries must be >= 0");
        }
    }
}
