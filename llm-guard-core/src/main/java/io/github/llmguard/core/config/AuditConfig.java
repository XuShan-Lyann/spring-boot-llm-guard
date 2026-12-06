package io.github.llmguard.core.config;

/**
 * Immutable configuration for structured audit logging.
 */
public record AuditConfig(boolean enabled, boolean logPayload, int maxPayloadLength) {

    public static final AuditConfig DEFAULT = new AuditConfig(true, false, 500);

    public AuditConfig {
        if (maxPayloadLength <= 0) {
            maxPayloadLength = 500;
        }
    }
}
