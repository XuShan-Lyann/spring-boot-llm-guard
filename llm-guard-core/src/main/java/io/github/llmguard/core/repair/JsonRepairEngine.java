package io.github.llmguard.core.repair;

import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;

/**
 * Cleans raw LLM output, validates deserialization, and drives silent self-repair retries on parse errors.
 */
public interface JsonRepairEngine {

    /**
     * Performs zero-token local sanitization (stripping Markdown fences and extracting outer JSON payload).
     */
    String sanitize(String rawContent);

    /**
     * Parses the initial response into {@code targetType}, invoking {@code invoker} for repair retries if needed.
     */
    <T> RepairResult<T> parseOrRepair(
            LlmRequest originalRequest,
            LlmResponse initialResponse,
            Class<T> targetType,
            RepairInvoker invoker
    );
}
