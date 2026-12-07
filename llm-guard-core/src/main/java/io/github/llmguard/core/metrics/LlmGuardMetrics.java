package io.github.llmguard.core.metrics;

import io.github.llmguard.core.audit.AuditRecord;

/**
 * Metrics hook SPI called alongside {@code AuditLogger} for observability backends such as Micrometer.
 */
@FunctionalInterface
public interface LlmGuardMetrics {

    LlmGuardMetrics NOOP = record -> {};

    void record(AuditRecord record);
}
