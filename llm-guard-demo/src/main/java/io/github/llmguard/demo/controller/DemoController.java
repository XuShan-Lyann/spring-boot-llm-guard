package io.github.llmguard.demo.controller;

import io.github.llmguard.core.client.LlmGuardClient;
import io.github.llmguard.core.model.GuardedResult;
import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;
import io.github.llmguard.core.quota.BudgetQuotaStore;
import io.github.llmguard.core.quota.TokenQuotaStore;
import io.github.llmguard.demo.model.MovieReview;
import io.github.llmguard.demo.service.DemoRateLimitedService;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Demo endpoints showcasing failover, JSON self-repair, and token rate limiting without any external API keys.
 */
@RestController
@RequestMapping("/demo")
public class DemoController {

    private final LlmGuardClient llmGuardClient;
    private final DemoRateLimitedService rateLimitedService;
    private final TokenQuotaStore tokenQuotaStore;
    private final BudgetQuotaStore budgetQuotaStore;

    public DemoController(
            LlmGuardClient llmGuardClient,
            DemoRateLimitedService rateLimitedService,
            TokenQuotaStore tokenQuotaStore,
            BudgetQuotaStore budgetQuotaStore
    ) {
        this.llmGuardClient = llmGuardClient;
        this.rateLimitedService = rateLimitedService;
        this.tokenQuotaStore = tokenQuotaStore;
        this.budgetQuotaStore = budgetQuotaStore;
    }

    @GetMapping("/failover")
    public LlmResponse failover() {
        return llmGuardClient.chat(LlmRequest.ofUserPrompt("[DEMO:FAILOVER] Demonstrate automatic failover"));
    }

    @GetMapping("/json-repair")
    public GuardedResult<MovieReview> jsonRepair() {
        return llmGuardClient.chatForObjectWithMeta(
                LlmRequest.of(
                        "You return movie reviews as JSON.",
                        "[DEMO:JSON_REPAIR] Review Inception"
                ),
                MovieReview.class
        );
    }

    @GetMapping("/rate-limit")
    public LlmResponse rateLimit(@RequestParam(name = "userId", defaultValue = "u1") String userId) {
        return rateLimitedService.askWithQuota(userId);
    }

    @PostMapping("/rate-limit/reset")
    public Map<String, Object> resetRateLimit(@RequestParam(name = "userId", defaultValue = "u1") String userId) {
        String key = "demo:" + userId;
        tokenQuotaStore.reset(key);
        return Map.of("reset", true, "quotaKey", key);
    }

    @GetMapping("/budget-limit")
    public LlmResponse budgetLimit(@RequestParam(name = "userId", defaultValue = "u1") String userId) {
        return rateLimitedService.askWithBudget(userId);
    }

    @PostMapping("/budget-limit/reset")
    public Map<String, Object> resetBudgetLimit(@RequestParam(name = "userId", defaultValue = "u1") String userId) {
        String key = "demo-budget:" + userId;
        budgetQuotaStore.reset(key, "USD");
        return Map.of("reset", true, "budgetKey", key, "currency", "USD");
    }
}
