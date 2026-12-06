package io.github.llmguard.autoconfigure.aspect;

import io.github.llmguard.core.annotation.LlmRateLimit;
import io.github.llmguard.core.audit.AuditLogger;
import io.github.llmguard.core.audit.AuditRecord;
import io.github.llmguard.core.audit.CallStatus;
import io.github.llmguard.core.audit.TraceIdGenerator;
import io.github.llmguard.core.context.TokenUsageContext;
import io.github.llmguard.core.exception.QuotaExceededException;
import io.github.llmguard.core.model.TokenUsage;
import io.github.llmguard.core.quota.QuotaStatus;
import io.github.llmguard.core.quota.TokenQuotaStore;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;

/**
 * Spring AOP aspect enforcing {@link LlmRateLimit} token budgets with SpEL key resolution.
 */
@Aspect
public class LlmRateLimitAspect {

    private static final Logger log = LoggerFactory.getLogger(LlmRateLimitAspect.class);
    private static final String FALLBACK_KEY = "anonymous";

    private final TokenQuotaStore quotaStore;
    private final AuditLogger auditLogger;
    private final ExpressionParser expressionParser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();
    private final ConcurrentHashMap<String, Expression> expressionCache = new ConcurrentHashMap<>();

    public LlmRateLimitAspect(TokenQuotaStore quotaStore, AuditLogger auditLogger) {
        this.quotaStore = Objects.requireNonNull(quotaStore, "quotaStore must not be null");
        this.auditLogger = Objects.requireNonNull(auditLogger, "auditLogger must not be null");
    }

    @Around("@annotation(rateLimit)")
    public Object enforceRateLimit(ProceedingJoinPoint joinPoint, LlmRateLimit rateLimit) throws Throwable {
        if (rateLimit.maxTokens() <= 0) {
            throw new IllegalArgumentException("@LlmRateLimit maxTokens must be > 0");
        }
        if (rateLimit.windowSeconds() <= 0) {
            throw new IllegalArgumentException("@LlmRateLimit windowSeconds must be > 0");
        }

        String quotaKey = resolveQuotaKey(joinPoint, rateLimit.key());
        QuotaStatus status = quotaStore.check(quotaKey, rateLimit.maxTokens(), rateLimit.windowSeconds());
        if (!status.allowed()) {
            auditLogger.record(new AuditRecord(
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
                    null
            ));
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
                quotaStore.consume(quotaKey, consumed.totalTokens(), rateLimit.windowSeconds());
            }
        }
    }

    private String resolveQuotaKey(ProceedingJoinPoint joinPoint, String keyExpression) {
        if (keyExpression == null || keyExpression.isBlank()) {
            log.warn("@LlmRateLimit key expression is blank; falling back to '{}'", FALLBACK_KEY);
            return FALLBACK_KEY;
        }
        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Object target = joinPoint.getTarget();
        Method targetMethod = target != null
                ? AopUtils.getMostSpecificMethod(signature.getMethod(), target.getClass())
                : signature.getMethod();

        MethodBasedEvaluationContext evalContext = new MethodBasedEvaluationContext(
                target,
                targetMethod,
                joinPoint.getArgs(),
                parameterNameDiscoverer
        );
        Expression expression = expressionCache.computeIfAbsent(keyExpression, expressionParser::parseExpression);
        Object value = expression.getValue(evalContext);
        String resolved = value == null ? null : String.valueOf(value);
        if (resolved == null || resolved.isBlank()) {
            log.warn("@LlmRateLimit SpEL expression '{}' evaluated to null/blank on {}; falling back to '{}'",
                    keyExpression, targetMethod.getName(), FALLBACK_KEY);
            return FALLBACK_KEY;
        }
        return resolved;
    }
}
