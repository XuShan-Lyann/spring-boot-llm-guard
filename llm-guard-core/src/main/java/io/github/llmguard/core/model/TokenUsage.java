package io.github.llmguard.core.model;

/**
 * Immutable token consumption snapshot supporting accumulation across retries.
 */
public record TokenUsage(long promptTokens, long completionTokens, long totalTokens, boolean estimated) {

    public static final TokenUsage ZERO = new TokenUsage(0, 0, 0, false);

    public TokenUsage plus(TokenUsage other) {
        if (other == null) {
            return this;
        }
        return new TokenUsage(
                this.promptTokens + other.promptTokens,
                this.completionTokens + other.completionTokens,
                this.totalTokens + other.totalTokens,
                this.estimated || other.estimated
        );
    }
}
