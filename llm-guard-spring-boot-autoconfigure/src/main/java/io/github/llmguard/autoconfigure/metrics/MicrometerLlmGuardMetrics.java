package io.github.llmguard.autoconfigure.metrics;

import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;

/**
 * Micrometer-backed {@link LlmGuardMetrics} recording Prometheus-friendly counters and latency timers.
 */
public class MicrometerLlmGuardMetrics implements LlmGuardMetrics {

    private final MeterRegistry registry;

    public MicrometerLlmGuardMetrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry, "registry must not be null");
    }

    @Override
    public void record(AuditRecord record) {
        if (record == null) {
            return;
        }
        try {
            CallStatus status = record.status() == null ? CallStatus.FAILED : record.status();
            String provider = safeTag(record.provider(), "unknown");
            String model = safeTag(record.model(), "unknown");
            String statusTag = status.name();
            String errorCode = safeTag(record.errorCode(), "none");
            String currency = safeTag(record.currency(), "USD");

            Counter.builder("llm.guard.requests")
                    .description("Total number of governed LLM requests")
                    .tag("provider", provider)
                    .tag("model", model)
                    .tag("status", statusTag)
                    .tag("error_code", errorCode)
                    .register(registry)
                    .increment();

            if (status != CallStatus.QUOTA_EXCEEDED && status != CallStatus.BUDGET_EXCEEDED) {
                Timer.builder("llm.guard.request.duration")
                        .description("Latency distribution of governed LLM calls")
                        .tag("provider", provider)
                        .tag("model", model)
                        .tag("status", statusTag)
                        .register(registry)
                        .record(Duration.ofMillis(Math.max(0L, record.latencyMs())));
            }

            if (record.promptTokens() > 0) {
                Counter.builder("llm.guard.tokens")
                        .description("Total LLM tokens consumed")
                        .tag("provider", provider)
                        .tag("model", model)
                        .tag("type", "prompt")
                        .register(registry)
                        .increment(record.promptTokens());
            }
            if (record.completionTokens() > 0) {
                Counter.builder("llm.guard.tokens")
                        .description("Total LLM tokens consumed")
                        .tag("provider", provider)
                        .tag("model", model)
                        .tag("type", "completion")
                        .register(registry)
                        .increment(record.completionTokens());
            }
            if (record.totalTokens() > 0) {
                Counter.builder("llm.guard.tokens")
                        .description("Total LLM tokens consumed")
                        .tag("provider", provider)
                        .tag("model", model)
                        .tag("type", "total")
                        .register(registry)
                        .increment(record.totalTokens());
            }

            if (record.failoverCount() > 0) {
                Counter.builder("llm.guard.failovers")
                        .description("Number of provider failovers triggered")
                        .tag("provider", provider)
                        .tag("model", model)
                        .register(registry)
                        .increment(record.failoverCount());
            }

            if (record.repairAttempts() > 0) {
                String outcome = status == CallStatus.SUCCESS ? "success" : "failed";
                Counter.builder("llm.guard.repairs")
                        .description("Number of structured JSON self-repair attempts")
                        .tag("provider", provider)
                        .tag("model", model)
                        .tag("outcome", outcome)
                        .register(registry)
                        .increment(record.repairAttempts());
            }

            if (record.costMicros() > 0) {
                Counter.builder("llm.guard.cost.micros")
                        .description("Estimated LLM monetary spend in micro-units (1 unit = 1,000,000 micros)")
                        .tag("provider", provider)
                        .tag("model", model)
                        .tag("currency", currency)
                        .register(registry)
                        .increment(record.costMicros());
            }

            if (status == CallStatus.QUOTA_EXCEEDED || status == CallStatus.BUDGET_EXCEEDED) {
                Counter.builder("llm.guard.blocks")
                        .description("Number of calls blocked by quota or budget guards")
                        .tag("reason", status.name().toLowerCase(Locale.ROOT))
                        .register(registry)
                        .increment();
            }
        } catch (RuntimeException ignored) {
            // Metrics failures must never interrupt business calls.
        }
    }

    private static String safeTag(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value.trim();
    }
}
