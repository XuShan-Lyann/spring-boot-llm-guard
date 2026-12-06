package io.github.llmguard.core.audit;

import java.util.UUID;
import org.slf4j.MDC;

/**
 * Resolves the active traceId from SLF4J MDC or generates a short 12-character hex identifier.
 */
public final class TraceIdGenerator {

    private static final String MDC_TRACE_ID_KEY = "traceId";

    private TraceIdGenerator() {
    }

    public static String currentOrGenerate() {
        String existing = MDC.get(MDC_TRACE_ID_KEY);
        if (existing != null && !existing.isBlank()) {
            return existing.trim();
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}
