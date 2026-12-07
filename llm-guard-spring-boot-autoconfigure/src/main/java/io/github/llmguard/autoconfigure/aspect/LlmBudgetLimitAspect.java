package io.github.llmguard.autoconfigure.aspect;

import io.github.llmguard.core.annotation.LlmBudgetLimit;
import io.github.llmguard.core.audit.AuditLogger;
import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.github.llmguard.core.audit.TraceIdGenerator;
import io.github.llmguard.core.context.TokenUsageContext;
import io.github.llmguard.core.cost.PricingConfig;
import io.github.llmguard.core.exception.BudgetExceededException;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.github.llmguard.core.quota.BudgetQuotaStore;
import io.github.llmguard.core.quota.QuotaStatus;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * Spring AOP aspect enforcing {@link LlmBudgetLimit} monetary budgets.
 */
@Aspect
@Order(LlmBudgetLimitAspect.DEFAULT_ORDER)
public class LlmBudgetLimitAspect {

    public static final int DEFAULT_ORDER = Ordered.HIGHEST_PRECEDENCE + 110;
    private static final Logger log = LoggerFactory.getLogger(LlmBudgetLimitAspect.class);

    private final BudgetQuotaStore budgetQuotaStore;
    private final AuditLogger auditLogger;
    private final LlmGuardMetrics metrics;
    private final SpelKeyResolver keyResolver = new SpelKeyResolver();

    public LlmBudgetLimitAspect(
            BudgetQuotaStore budgetQuotaStore,
            AuditLogger auditLogger,
            LlmGuardMetrics metrics
    ) {
        this.budgetQuotaStore = Objects.requireNonNull(budgetQuotaStore, "budgetQuotaStore must not be null");
        this.auditLogger = Objects.requireNonNull(auditLogger, "auditLogger must not be null");
        this.metrics = metrics == null ? LlmGuardMetrics.NOOP : metrics;
    }

    @Around("@annotation(budgetLimit)")
    public Object enforceBudgetLimit(ProceedingJoinPoint joinPoint, LlmBudgetLimit budgetLimit) throws Throwable {
        if (budgetLimit.maxBudget() <= 0d) {
            throw new IllegalArgumentException("@LlmBudgetLimit maxBudget must be > 0");
        }
        if (budgetLimit.windowSeconds() <= 0) {
            throw new IllegalArgumentException("@LlmBudgetLimit windowSeconds must be > 0");
        }

        long maxBudgetMicros = PricingConfig.amountToMicros(budgetLimit.maxBudget());
        if (maxBudgetMicros <= 0L) {
            throw new IllegalArgumentException("@LlmBudgetLimit maxBudget must be >= 0.000001");
        }
        String currency = (budgetLimit.currency() == null || budgetLimit.currency().isBlank())
                ? "USD"
                : budgetLimit.currency().trim().toUpperCase(Locale.ROOT);

        String budgetKey = keyResolver.resolve(joinPoint, budgetLimit.key(), "@LlmBudgetLimit");
        QuotaStatus status = budgetQuotaStore.check(budgetKey, maxBudgetMicros, currency, budgetLimit.windowSeconds());
        if (!status.allowed()) {
            AuditRecord blockedRecord = new AuditRecord(
                    TraceIdGenerator.currentOrGenerate(),
                    Instant.now(),
                    null,
                    null,
                    CallStatus.BUDGET_EXCEEDED,
                    0L,
                    0L,
                    0L,
                    0L,
                    false,
                    0,
                    0,
                    "BUDGET_EXCEEDED",
                    budgetLimit.message(),
                    null,
                    null,
                    0L,
                    currency
            );
            auditLogger.record(blockedRecord);
            try {
                metrics.record(blockedRecord);
            } catch (RuntimeException ignored) {
            }
            throw new BudgetExceededException(
                    budgetKey,
                    status.usedTokens(),
                    status.maxTokens(),
                    currency,
                    status.resetAfterSeconds(),
                    budgetLimit.message()
            );
        }

        TokenUsageContext.enter();
        try {
            return joinPoint.proceed();
        } finally {
            TokenUsageContext.UsageSnapshot snapshot = TokenUsageContext.exitWithCost();
            snapshot.costMicrosByCurrency().forEach((spentCurrency, amount) -> {
                if (amount > 0L && !currency.equalsIgnoreCase(spentCurrency)) {
                    log.warn("Cross-currency spend ({} {}) detected under @LlmBudgetLimit(currency={}) for key '{}'; skipping unscaled deduction",
                            amount, spentCurrency, currency, budgetKey);
                }
            });
            long spentMicros = snapshot.costMicrosForCurrency(currency);
            if (spentMicros > 0L) {
                try {
                    budgetQuotaStore.consume(budgetKey, spentMicros, currency, budgetLimit.windowSeconds());
                } catch (RuntimeException ex) {
                    log.warn("Failed to record monetary budget usage for key '{}' ({} {}): {}",
                            budgetKey, spentMicros, currency, ex.getMessage());
                }
            }
        }
    }
}
