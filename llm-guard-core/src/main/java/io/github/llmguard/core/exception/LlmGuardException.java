package io.github.llmguard.core.exception;

/**
 * Base unchecked exception for all governance errors raised by spring-boot-llm-guard.
 */
public abstract class LlmGuardException extends RuntimeException {

    private final String errorCode;

    protected LlmGuardException(String errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }

    protected LlmGuardException(String errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode;
    }

    public String getErrorCode() {
        return errorCode;
    }
}
