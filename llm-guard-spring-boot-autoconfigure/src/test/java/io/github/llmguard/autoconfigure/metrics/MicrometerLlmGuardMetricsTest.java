package io.github.llmguard.autoconfigure.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class MicrometerLlmGuardMetricsTest {

    @Test
    void shouldRecordAllPrometheusCountersAndTimers() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        MicrometerLlmGuardMetrics metrics = new MicrometerLlmGuardMetrics(registry);

        metrics.record(new AuditRecord(
                "t1", Instant.now(), "backup", "gpt-4o-mini", CallStatus.SUCCESS,
                125L, 40L, 60L, 100L, false, 1, 2, null, null, null, null, 2500L, "USD"
        ));
        metrics.record(new AuditRecord(
                "t2", Instant.now(), null, null, CallStatus.QUOTA_EXCEEDED,
                0L, 0L, 0L, 0L, false, 0, 0, "QUOTA_EXCEEDED", "blocked", null, null, 0L, null
        ));
        metrics.record(new AuditRecord(
                "t3", Instant.now(), null, null, CallStatus.BUDGET_EXCEEDED,
                0L, 0L, 0L, 0L, false, 0, 0, "BUDGET_EXCEEDED", "blocked", null, null, 0L, "USD"
        ));

        assertThat(registry.get("llm.guard.requests")
                .tag("provider", "backup").tag("status", "SUCCESS").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("llm.guard.request.duration")
                .tag("provider", "backup").timer().count()).isEqualTo(1L);
        assertThat(registry.find("llm.guard.request.duration")
                .tag("status", "QUOTA_EXCEEDED").timer()).isNull();
        assertThat(registry.find("llm.guard.request.duration")
                .tag("status", "BUDGET_EXCEEDED").timer()).isNull();
        assertThat(registry.get("llm.guard.tokens")
                .tag("type", "prompt").counter().count()).isEqualTo(40.0);
        assertThat(registry.get("llm.guard.tokens")
                .tag("type", "completion").counter().count()).isEqualTo(60.0);
        assertThat(registry.get("llm.guard.tokens")
                .tag("type", "total").counter().count()).isEqualTo(100.0);
        assertThat(registry.get("llm.guard.failovers").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("llm.guard.repairs")
                .tag("outcome", "success").counter().count()).isEqualTo(2.0);
        assertThat(registry.get("llm.guard.cost.micros")
                .tag("currency", "USD").counter().count()).isEqualTo(2500.0);
        assertThat(registry.get("llm.guard.blocks")
                .tag("reason", "quota_exceeded").counter().count()).isEqualTo(1.0);
        assertThat(registry.get("llm.guard.blocks")
                .tag("reason", "budget_exceeded").counter().count()).isEqualTo(1.0);
    }
}
