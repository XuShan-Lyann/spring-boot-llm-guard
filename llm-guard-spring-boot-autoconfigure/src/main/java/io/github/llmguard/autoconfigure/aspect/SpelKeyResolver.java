package io.github.llmguard.autoconfigure.aspect;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.expression.EvaluationException;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.ParseException;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;

/**
 * Thread-safe SpEL key resolver with read-only binding sandbox, compiled expression caching,
 * and parameter name discovery reuse.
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

        Object[] args = joinPoint.getArgs();
        SimpleEvaluationContext.Builder builder = SimpleEvaluationContext.forReadOnlyDataBinding();
        SimpleEvaluationContext evalContext = target != null
                ? builder.withRootObject(target).build()
                : builder.build();

        String[] paramNames = parameterNameDiscoverer.getParameterNames(targetMethod);
        if (args != null) {
            for (int i = 0; i < args.length; i++) {
                Object arg = args[i];
                evalContext.setVariable("p" + i, arg);
                evalContext.setVariable("a" + i, arg);
                if (paramNames != null && i < paramNames.length && paramNames[i] != null) {
                    evalContext.setVariable(paramNames[i], arg);
                }
            }
        }

        Object value;
        try {
            Expression expression = expressionCache.computeIfAbsent(keyExpression, expressionParser::parseExpression);
            value = expression.getValue(evalContext);
        } catch (ParseException | EvaluationException ex) {
            throw new IllegalArgumentException(
                    "%s failed to resolve SpEL expression '%s' on %s: %s"
                            .formatted(annotationName, keyExpression, targetMethod.getName(), ex.getMessage()),
                    ex
            );
        }
        String resolved = value == null ? null : String.valueOf(value);
        if (resolved == null || resolved.isBlank()) {
            log.warn("{} SpEL expression '{}' evaluated to null/blank on {}; falling back to '{}'",
                    annotationName, keyExpression, targetMethod.getName(), FALLBACK_KEY);
            return FALLBACK_KEY;
        }
        return resolved;
    }
}
