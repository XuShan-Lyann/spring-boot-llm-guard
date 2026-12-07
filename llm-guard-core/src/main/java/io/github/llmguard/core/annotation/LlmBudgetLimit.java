package io.github.llmguard.core.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares monetary budget limiting over a business method using a SpEL budget key.
 * <p>
 * Cost accumulation relies on {@code ThreadLocal} ({@code TokenUsageContext}) and applies to
 * synchronous/blocking methods only (not {@code @Async}, {@code CompletableFuture}, or reactive return types).
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface LlmBudgetLimit {

    /**
     * SpEL expression used to compute the budget quota key.
     */
    String key() default "'global'";

    /**
     * Maximum monetary spend allowed within {@link #windowSeconds()} in {@link #currency()}. Must be > 0.
     */
    double maxBudget();

    /**
     * Currency code (e.g., USD, CNY).
     */
    String currency() default "USD";

    /**
     * Fixed window length in seconds.
     */
    long windowSeconds() default 86400L;

    /**
     * Error message used when throwing {@code BudgetExceededException}.
     */
    String message() default "LLM monetary budget exceeded";
}
