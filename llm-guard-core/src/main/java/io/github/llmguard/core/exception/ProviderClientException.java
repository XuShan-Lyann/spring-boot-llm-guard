package io.github.llmguard.core.exception;

/**
 * Thrown immediately on non-retryable upstream 4xx client errors (400/401/403/404, etc.).
 */
public class ProviderClientException extends LlmGuardException {

    private final String providerName;
    private final int httpStatus;

    public ProviderClientException(String providerName, int httpStatus, String message) {
        super("PROVIDER_CLIENT_ERROR_" + httpStatus, message);
        this.providerName = providerName;
        this.httpStatus = httpStatus;
    }

    public String getProviderName() {
        return providerName;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
