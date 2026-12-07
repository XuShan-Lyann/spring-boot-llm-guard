package io.github.llmguard.core.cost;

import io.github.llmguard.core.model.TokenUsage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

/**
 * Per-1M-token pricing configuration for a provider, using integer micro-units (1 unit = 1,000,000 micros).
 */
public record PricingConfig(
        BigDecimal inputCostPerMillion,
        BigDecimal outputCostPerMillion,
        String currency
) {
    private static final BigDecimal ONE_MILLION = BigDecimal.valueOf(1_000_000L);

    public static final PricingConfig FREE = new PricingConfig(BigDecimal.ZERO, BigDecimal.ZERO, "USD");

    public PricingConfig {
        inputCostPerMillion = inputCostPerMillion == null ? BigDecimal.ZERO : inputCostPerMillion;
        outputCostPerMillion = outputCostPerMillion == null ? BigDecimal.ZERO : outputCostPerMillion;
        if (inputCostPerMillion.signum() < 0) {
            throw new IllegalArgumentException("inputCostPerMillion must be >= 0");
        }
        if (outputCostPerMillion.signum() < 0) {
            throw new IllegalArgumentException("outputCostPerMillion must be >= 0");
        }
        currency = (currency == null || currency.isBlank()) ? "USD" : currency.trim().toUpperCase(Locale.ROOT);
    }

    /**
     * Computes exact token cost in micro-units (1/1,000,000 of {@link #currency()}).
     * Because input/output rates are per 1M tokens, multiplying tokens by per-1M rate yields micros directly.
     */
    public long calculateCostMicros(TokenUsage usage) {
        if (usage == null || (usage.promptTokens() <= 0 && usage.completionTokens() <= 0)) {
            return 0L;
        }
        BigDecimal inputMicros = inputCostPerMillion.multiply(BigDecimal.valueOf(Math.max(0L, usage.promptTokens())));
        BigDecimal outputMicros = outputCostPerMillion.multiply(BigDecimal.valueOf(Math.max(0L, usage.completionTokens())));
        return inputMicros.add(outputMicros)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }

    public static BigDecimal microsToAmount(long micros) {
        return BigDecimal.valueOf(micros).divide(ONE_MILLION, 6, RoundingMode.UNNECESSARY);
    }

    public static long amountToMicros(double amount) {
        if (Double.isNaN(amount) || Double.isInfinite(amount) || amount < 0d) {
            throw new IllegalArgumentException("amount must be finite and >= 0");
        }
        return BigDecimal.valueOf(amount)
                .movePointRight(6)
                .setScale(0, RoundingMode.HALF_UP)
                .longValueExact();
    }
}
