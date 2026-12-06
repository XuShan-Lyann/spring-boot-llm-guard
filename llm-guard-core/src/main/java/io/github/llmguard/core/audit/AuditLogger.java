package io.github.llmguard.core.audit;

/**
 * Emits structured audit records. Implementations must never throw exceptions into caller business flows.
 */
public interface AuditLogger {

    void record(AuditRecord record);
}
