package io.github.llmguard.autoconfigure.aspect;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import org.aspectj.lang.ProceedingJoinPoint;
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
 * Thread-safe SpEL key resolver with compiled expression caching and parameter name discovery reuse.
 */
final class SpelKeyResolver {

    private static final Logger log = LoggerFactory.getLogger(SpelKeyResolver.class);
    private static final String FALLBACK_KEY = "anonymous";

    private final ExpressionParser expressionParser = new SpelExpressionParser();
    private final ParameterNameDiscoverer parameterNameDiscoverer = new DefaultParameterNameDiscoverer();
    private final ConcurrentHashMap<String, Expression> expressionCache = new ConcurrentHashMap<>();

    String resolve(ProceedingJoinPoint joinPoint, String keyExpression, String annotationName) {
        if (keyExpression == null || keyExpression.isBlank()) {
            log.warn("{} key expression is blank; falling back to '{}'", annotationName, FALLBACK_KEY);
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
            log.warn("{} SpEL expression '{}' evaluated to null/blank on {}; falling back to '{}'",
                    annotationName, keyExpression, targetMethod.getName(), FALLBACK_KEY);
            return FALLBACK_KEY;
        }
        return resolved;
    }
}
