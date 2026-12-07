package io.github.llmguard.core.quota;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class InMemoryTokenQuotaStoreTest {

    @Test
    void shouldEnforceWindowAndResetAfterExpiration() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneId.of("UTC");
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };

        InMemoryTokenQuotaStore store = new InMemoryTokenQuotaStore(mutableClock);

        QuotaStatus initial = store.check("user:1", 100, 60);
        assertThat(initial.allowed()).isTrue();
        assertThat(initial.remainingTokens()).isEqualTo(100);

        long afterFirst = store.consume("user:1", 120, 60);
        assertThat(afterFirst).isEqualTo(120);

        QuotaStatus blocked = store.check("user:1", 100, 60);
        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.usedTokens()).isEqualTo(120);
        assertThat(blocked.remainingTokens()).isZero();

        // Advance beyond 60s window
        now.set(now.get().plusSeconds(61));
        QuotaStatus refreshed = store.check("user:1", 100, 60);
        assertThat(refreshed.allowed()).isTrue();
        assertThat(refreshed.usedTokens()).isZero();
        assertThat(refreshed.remainingTokens()).isEqualTo(100);

        store.consume("user:1", 30, 60);
        // Bucket keeps its original 60s window even if a caller queries with a shorter window
        now.set(now.get().plusSeconds(20));
        QuotaStatus midWindow = store.check("user:1", 100, 10);
        assertThat(midWindow.usedTokens()).isEqualTo(30);
        assertThat(midWindow.resetAfterSeconds()).isEqualTo(40);

        store.reset("user:1");
        assertThat(store.check("user:1", 100, 60).usedTokens()).isZero();
    }

    @Test
    void shouldMaintainExactTotalUnderConcurrentConsume() throws Exception {
        InMemoryTokenQuotaStore store = new InMemoryTokenQuotaStore();
        int threads = 16;
        int iterations = 100;
        try (ExecutorService pool = Executors.newFixedThreadPool(threads)) {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                tasks.add(() -> {
                    for (int i = 0; i < iterations; i++) {
                        store.consume("concurrent-key", 10, 3600);
                    }
                    return null;
                });
            }
            List<Future<Void>> futures = pool.invokeAll(tasks);
            for (Future<Void> f : futures) {
                f.get();
            }
        }
        QuotaStatus status = store.check("concurrent-key", 100_000, 3600);
        assertThat(status.usedTokens()).isEqualTo((long) threads * iterations * 10L);
    }
}
