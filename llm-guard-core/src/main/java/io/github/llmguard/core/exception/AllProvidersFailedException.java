package io.github.llmguard.core.exception;

import java.util.List;

/**
 * Thrown when all configured providers fail with retryable errors (timeout, 429, 5xx, network).
 */
public class AllProvidersFailedException extends LlmGuardException {

    private final List<ProviderFailure> failures;

    public AllProvidersFailedException(List<ProviderFailure> failures) {
        super("ALL_PROVIDERS_FAILED", "All configured LLM providers failed: " + failures);
        this.failures = List.copyOf(failures);
    }

    public List<ProviderFailure> getFailures() {
        return failures;
    }
}
