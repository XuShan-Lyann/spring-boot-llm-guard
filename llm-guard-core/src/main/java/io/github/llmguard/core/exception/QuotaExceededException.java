package io.github.llmguard.core.exception;

/**
 * Thrown when the current time-window token quota for a key has been exhausted.
 */
public class QuotaExceededException extends LlmGuardException {

    private final String quotaKey;
    private final long usedTokens;
    private final long maxTokens;
    private final long resetAfterSeconds;

    public QuotaExceededException(String quotaKey, long usedTokens, long maxTokens,
                                  long resetAfterSeconds, String message) {
        super("QUOTA_EXCEEDED", message);
        this.quotaKey = quotaKey;
        this.usedTokens = usedTokens;
        this.maxTokens = maxTokens;
        this.resetAfterSeconds = resetAfterSeconds;
    }

    public String getQuotaKey() {
        return quotaKey;
    }

    public long getUsedTokens() {
        return usedTokens;
    }

    public long getMaxTokens() {
        return maxTokens;
    }

    public long getResetAfterSeconds() {
        return resetAfterSeconds;
    }
}
