package io.github.llmguard.core.token;

import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.TokenUsage;

/**
 * Fallback token estimator used when an upstream compatible provider omits the {@code usage} object.
 */
public interface TokenEstimator {

    long estimateText(String text);

    TokenUsage estimate(LlmRequest request, String responseContent);
}
