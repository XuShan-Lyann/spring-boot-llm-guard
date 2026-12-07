package io.github.llmguard.core.audit;

/**
 * Outcome status of an audited LLM governance operation.
 */
public enum CallStatus {
    SUCCESS,
    FAILED,
    QUOTA_EXCEEDED,
    BUDGET_EXCEEDED
}
