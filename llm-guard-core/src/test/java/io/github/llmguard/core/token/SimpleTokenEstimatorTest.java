package io.github.llmguard.core.token;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.TokenUsage;
import org.junit.jupiter.api.Test;

class SimpleTokenEstimatorTest {

    private final SimpleTokenEstimator estimator = new SimpleTokenEstimator();

    @Test
    void shouldEstimateCjkAsciiAndBlankTexts() {
        assertThat(estimator.estimateText("")).isZero();
        assertThat(estimator.estimateText("   ")).isZero();
        assertThat(estimator.estimateText("你好世界")).isEqualTo(6L);
        assertThat(estimator.estimateText("hello")).isEqualTo(2L);

        TokenUsage usage = estimator.estimate(LlmRequest.ofUserPrompt("请总结 hello world"), "完成");
        assertThat(usage.estimated()).isTrue();
        assertThat(usage.promptTokens()).isGreaterThan(0);
        assertThat(usage.completionTokens()).isEqualTo(3L);
        assertThat(usage.totalTokens()).isEqualTo(usage.promptTokens() + usage.completionTokens());
    }
}
