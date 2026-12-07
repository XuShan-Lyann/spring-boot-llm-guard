package io.github.llmguard.core.exception;

import io.github.llmguard.core.cost.PricingConfig;
import java.math.BigDecimal;

/**
 * Thrown when the current time-window monetary budget for a key has been exhausted.
 */
public class BudgetExceededException extends LlmGuardException {

    private final String budgetKey;
    private final long usedMicros;
    private final long maxMicros;
    private final String currency;
    private final long resetAfterSeconds;

    public BudgetExceededException(
            String budgetKey,
            long usedMicros,
            long maxMicros,
            String currency,
            long resetAfterSeconds,
            String message
    ) {
        super("BUDGET_EXCEEDED", message);
        this.budgetKey = budgetKey;
        this.usedMicros = usedMicros;
        this.maxMicros = maxMicros;
        this.currency = currency;
        this.resetAfterSeconds = resetAfterSeconds;
    }

    public String getBudgetKey() {
        return budgetKey;
    }

    public long getUsedMicros() {
        return usedMicros;
    }

    public long getMaxMicros() {
        return maxMicros;
    }

    public String getCurrency() {
        return currency;
    }

    public long getResetAfterSeconds() {
        return resetAfterSeconds;
    }

    public BigDecimal getUsedAmount() {
        return PricingConfig.microsToAmount(usedMicros);
    }

    public BigDecimal getMaxAmount() {
        return PricingConfig.microsToAmount(maxMicros);
    }
}
