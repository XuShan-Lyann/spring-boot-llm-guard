package io.github.llmguard.core.context;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.llmguard.core.model.TokenUsage;
import org.junit.jupiter.api.Test;

class TokenUsageContextTest {

    @Test
    void shouldSupportNestedFramesAndCleanThreadLocal() {
        assertThat(TokenUsageContext.isActive()).isFalse();

        TokenUsageContext.enter();
        assertThat(TokenUsageContext.isActive()).isTrue();
        TokenUsageContext.record(new TokenUsage(10, 20, 30, false), 100_000L, "USD");

        TokenUsageContext.enter();
        TokenUsageContext.record(new TokenUsage(5, 15, 20, true), 50_000L, "CNY");
        TokenUsageContext.UsageSnapshot inner = TokenUsageContext.exitWithCost();
        assertThat(inner.tokenUsage().totalTokens()).isEqualTo(20);
        assertThat(inner.costMicros()).isEqualTo(50_000L);
        assertThat(inner.costMicrosForCurrency("CNY")).isEqualTo(50_000L);
        assertThat(inner.costMicrosForCurrency("USD")).isZero();
        assertThat(TokenUsageContext.isActive()).isTrue();

        TokenUsageContext.UsageSnapshot outer = TokenUsageContext.exitWithCost();
        assertThat(outer.tokenUsage().promptTokens()).isEqualTo(15);
        assertThat(outer.tokenUsage().completionTokens()).isEqualTo(35);
        assertThat(outer.tokenUsage().totalTokens()).isEqualTo(50);
        assertThat(outer.tokenUsage().estimated()).isTrue();
        assertThat(outer.costMicros()).isEqualTo(150_000L);
        assertThat(outer.costMicrosForCurrency("USD")).isEqualTo(100_000L);
        assertThat(outer.costMicrosForCurrency("CNY")).isEqualTo(50_000L);
        assertThat(TokenUsageContext.isActive()).isFalse();
    }
}
