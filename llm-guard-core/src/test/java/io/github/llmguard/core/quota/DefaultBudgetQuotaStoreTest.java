package io.github.llmguard.core.quota;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class DefaultBudgetQuotaStoreTest {

    @Test
    void shouldIsolateCurrenciesAndRespectWindowExpiration() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-01-01T00:00:00Z"));
        Clock clock = new Clock() {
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

        DefaultBudgetQuotaStore budgetStore = new DefaultBudgetQuotaStore(new InMemoryTokenQuotaStore(clock));

        assertThat(budgetStore.check("team-a", 100_000L, "USD", 60).allowed()).isTrue();
        budgetStore.consume("team-a", 120_000L, "USD", 60);

        QuotaStatus usdBlocked = budgetStore.check("team-a", 100_000L, "USD", 60);
        assertThat(usdBlocked.allowed()).isFalse();
        assertThat(usdBlocked.usedTokens()).isEqualTo(120_000L);

        // CNY namespace must remain unaffected
        assertThat(budgetStore.check("team-a", 100_000L, "CNY", 60).allowed()).isTrue();

        now.set(now.get().plusSeconds(61));
        assertThat(budgetStore.check("team-a", 100_000L, "USD", 60).allowed()).isTrue();

        budgetStore.consume("team-a", 50_000L, "USD", 60);
        budgetStore.reset("team-a", "USD");
        assertThat(budgetStore.check("team-a", 100_000L, "USD", 60).usedTokens()).isZero();
    }
}
