package io.github.llmguard.core.exception;

/**
 * Thrown when structured JSON parsing fails even after local sanitization and repair retries.
 */
public class JsonRepairFailedException extends LlmGuardException {

    private final String lastRawContent;
    private final int attempts;

    public JsonRepairFailedException(String lastRawContent, int attempts, String message, Throwable cause) {
        super("JSON_REPAIR_FAILED", message, cause);
        this.lastRawContent = lastRawContent;
        this.attempts = attempts;
    }

    public String getLastRawContent() {
        return lastRawContent;
    }

    public int getAttempts() {
        return attempts;
    }
}
