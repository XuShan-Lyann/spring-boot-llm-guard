package io.github.llmguard.autoconfigure.aspect;

import io.github.llmguard.core.annotation.LlmRateLimit;
import io.github.llmguard.core.audit.AuditLogger;
import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.github.llmguard.core.audit.TraceIdGenerator;
import io.github.llmguard.core.context.TokenUsageContext;
import io.github.llmguard.core.exception.QuotaExceededException;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.github.llmguard.core.model.TokenUsage;
import io.github.llmguard.core.quota.QuotaStatus;
import io.github.llmguard.core.quota.TokenQuotaStore;
import java.time.Instant;
import java.util.Objects;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

/**
 * Spring AOP aspect enforcing {@link LlmRateLimit} token budgets with SpEL key resolution.
 */
@Aspect
@Order(LlmRateLimitAspect.DEFAULT_ORDER)
public class LlmRateLimitAspect {

    public static final int DEFAULT_ORDER = Ordered.HIGHEST_PRECEDENCE + 100;
    private static final Logger log = LoggerFactory.getLogger(LlmRateLimitAspect.class);

    private final TokenQuotaStore quotaStore;
    private final AuditLogger auditLogger;
    private final LlmGuardMetrics metrics;
    private final SpelKeyResolver keyResolver = new SpelKeyResolver();

    public LlmRateLimitAspect(TokenQuotaStore quotaStore, AuditLogger auditLogger) {
        this(quotaStore, auditLogger, LlmGuardMetrics.NOOP);
    }

    public LlmRateLimitAspect(TokenQuotaStore quotaStore, AuditLogger auditLogger, LlmGuardMetrics metrics) {
        this.quotaStore = Objects.requireNonNull(quotaStore, "quotaStore must not be null");
        this.auditLogger = Objects.requireNonNull(auditLogger, "auditLogger must not be null");
        this.metrics = metrics == null ? LlmGuardMetrics.NOOP : metrics;
    }

    @Around("@annotation(rateLimit)")
    public Object enforceRateLimit(ProceedingJoinPoint joinPoint, LlmRateLimit rateLimit) throws Throwable {
        if (rateLimit.maxTokens() <= 0) {
            throw new IllegalArgumentException("@LlmRateLimit maxTokens must be > 0");
        }
        if (rateLimit.windowSeconds() <= 0) {
            throw new IllegalArgumentException("@LlmRateLimit windowSeconds must be > 0");
        }

        String quotaKey = keyResolver.resolve(joinPoint, rateLimit.key(), "@LlmRateLimit");
        QuotaStatus status = quotaStore.check(quotaKey, rateLimit.maxTokens(), rateLimit.windowSeconds());
        if (!status.allowed()) {
            AuditRecord blockedRecord = new AuditRecord(
                    TraceIdGenerator.currentOrGenerate(),
                    Instant.now(),
                    null,
                    null,
                    CallStatus.QUOTA_EXCEEDED,
                    0L,
                    0L,
                    0L,
                    0L,
                    false,
                    0,
                    0,
                    "QUOTA_EXCEEDED",
                    rateLimit.message(),
                    null,
                    null,
                    0L,
                    null
            );
            auditLogger.record(blockedRecord);
            try {
                metrics.record(blockedRecord);
            } catch (RuntimeException ignored) {
            }
            throw new QuotaExceededException(
                    quotaKey,
                    status.usedTokens(),
                    status.maxTokens(),
                    status.resetAfterSeconds(),
                    rateLimit.message()
            );
        }

        TokenUsageContext.enter();
        try {
            return joinPoint.proceed();
        } finally {
            TokenUsage consumed = TokenUsageContext.exit();
            if (consumed.totalTokens() > 0) {
                try {
                    quotaStore.consume(quotaKey, consumed.totalTokens(), rateLimit.windowSeconds());
                } catch (RuntimeException ex) {
                    log.warn("Failed to record token quota usage for key '{}' ({} tokens): {}",
                            quotaKey, consumed.totalTokens(), ex.getMessage());
                }
            }
        }
    }
}
