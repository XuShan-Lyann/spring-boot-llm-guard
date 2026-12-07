package io.github.llmguard.demo.service;

import io.github.llmguard.core.annotation.LlmBudgetLimit;
import io.github.llmguard.core.annotation.LlmRateLimit;
import io.github.llmguard.core.client.LlmGuardClient;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;
import org.springframework.stereotype.Service;

/**
 * Demonstrates method-level token quota enforcement with {@link LlmRateLimit}.
 */
@Service
public class DemoRateLimitedService {

    private final LlmGuardClient llmGuardClient;

    public DemoRateLimitedService(LlmGuardClient llmGuardClient) {
        this.llmGuardClient = llmGuardClient;
    }

    @LlmRateLimit(
            key = "'demo:' + #userId",
            maxTokens = 100,
            windowSeconds = 60,
            message = "Token quota exceeded for user (max 100 tokens per 60s)"
    )
    public LlmResponse askWithQuota(String userId) {
        return llmGuardClient.chat(LlmRequest.ofUserPrompt("[DEMO:RATE_LIMIT] Hello from user " + userId));
    }

    @LlmBudgetLimit(
            key = "'demo-budget:' + #userId",
            maxBudget = 0.08,
            currency = "USD",
            windowSeconds = 60,
            message = "Monetary budget exceeded for user (max $0.08 per 60s)"
    )
    public LlmResponse askWithBudget(String userId) {
        return llmGuardClient.chat(LlmRequest.ofUserPrompt("[DEMO:RATE_LIMIT] Budget check for user " + userId));
    }
}
