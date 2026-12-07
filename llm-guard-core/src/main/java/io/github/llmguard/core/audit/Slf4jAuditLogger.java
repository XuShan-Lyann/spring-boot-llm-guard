package io.github.llmguard.core.audit;

import io.github.llmguard.core.config.AuditConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Default SLF4J-backed {@link AuditLogger} writing single-line key=value structured logs.
 */
public class Slf4jAuditLogger implements AuditLogger {

    private static final Logger log = LoggerFactory.getLogger(Slf4jAuditLogger.class);

    private final AuditConfig auditConfig;

    public Slf4jAuditLogger(AuditConfig auditConfig) {
        this.auditConfig = auditConfig == null ? AuditConfig.DEFAULT : auditConfig;
    }

    @Override
    public void record(AuditRecord record) {
        if (record == null || !auditConfig.enabled()) {
            return;
        }
        try {
            String line = formatLine(record);
            CallStatus status = record.status() == null ? CallStatus.FAILED : record.status();
            switch (status) {
                case SUCCESS -> log.info(line);
                case QUOTA_EXCEEDED, BUDGET_EXCEEDED -> log.warn(line);
                case FAILED -> log.error(line);
            }
            if (auditConfig.logPayload() && log.isDebugEnabled()) {
                log.debug("llm_guard_payload traceId={} request={} response={}",
                        safeValue(record.traceId()),
                        truncate(record.requestPayloadPreview(), auditConfig.maxPayloadLength()),
                        truncate(record.responsePayloadPreview(), auditConfig.maxPayloadLength()));
            }
        } catch (RuntimeException ignored) {
            // Audit logging must never break primary business execution.
        }
    }

    private String formatLine(AuditRecord record) {
        return "llm_guard_audit traceId=%s provider=%s model=%s status=%s latencyMs=%d promptTokens=%d completionTokens=%d totalTokens=%d tokenEstimated=%s costMicros=%d currency=%s failoverCount=%d repairAttempts=%d errorCode=%s"
                .formatted(
                        safeValue(record.traceId()),
                        safeValue(record.provider()),
                        safeValue(record.model()),
                        record.status(),
                        record.latencyMs(),
                        record.promptTokens(),
                        record.completionTokens(),
                        record.totalTokens(),
                        record.tokenEstimated(),
                        record.costMicros(),
                        safeValue(record.currency()),
                        record.failoverCount(),
                        record.repairAttempts(),
                        safeValue(record.errorCode())
                );
    }

    private static String safeValue(String value) {
        return (value == null || value.isBlank()) ? "-" : value.replace('\n', ' ').replace('\r', ' ');
    }

    private static String truncate(String value, int maxLength) {
        if (value == null) {
            return "-";
        }
        String singleLine = value.replace('\n', ' ').replace('\r', ' ');
        if (singleLine.length() <= maxLength) {
            return singleLine;
        }
        return singleLine.substring(0, maxLength) + "...(truncated)";
    }
}
