package io.github.llmguard.core.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares token-based rate limiting over a business method using a SpEL quota key.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface LlmRateLimit {

    /**
     * SpEL expression used to compute the quota key.
     */
    String key() default "'global'";

    /**
     * Maximum number of tokens allowed within {@link #windowSeconds()}. Must be positive.
     */
    long maxTokens();

    /**
     * Fixed window length in seconds.
     */
    long windowSeconds() default 3600L;

    /**
     * Error message used when throwing {@code QuotaExceededException}.
     */
    String message() default "LLM token quota exceeded";
}
