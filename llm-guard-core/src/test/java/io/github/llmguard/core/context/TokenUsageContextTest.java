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
        TokenUsageContext.record(new TokenUsage(10, 20, 30, false));

        TokenUsageContext.enter();
        TokenUsageContext.record(new TokenUsage(5, 15, 20, true));
        TokenUsage inner = TokenUsageContext.exit();
        assertThat(inner.totalTokens()).isEqualTo(20);
        assertThat(TokenUsageContext.isActive()).isTrue();

        TokenUsage outer = TokenUsageContext.exit();
        assertThat(outer.promptTokens()).isEqualTo(15);
        assertThat(outer.completionTokens()).isEqualTo(35);
        assertThat(outer.totalTokens()).isEqualTo(50);
        assertThat(outer.estimated()).isTrue();
        assertThat(TokenUsageContext.isActive()).isFalse();
    }
}
