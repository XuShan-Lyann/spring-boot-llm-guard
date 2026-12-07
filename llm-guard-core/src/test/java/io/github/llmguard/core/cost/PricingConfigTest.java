package io.github.llmguard.core.cost;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.llmguard.core.model.TokenUsage;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class PricingConfigTest {

    @Test
    void shouldCalculateExactMicroUnitsAndConvertAmounts() {
        PricingConfig pricing = new PricingConfig(
                new BigDecimal("1.50"),
                new BigDecimal("6.00"),
                "usd"
        );
        assertThat(pricing.currency()).isEqualTo("USD");

        // 2,000 prompt * 1.50 / 1M = $0.003 (3,000 micros)
        // 500 completion * 6.00 / 1M = $0.003 (3,000 micros)
        long micros = pricing.calculateCostMicros(new TokenUsage(2_000, 500, 2_500, false));
        assertThat(micros).isEqualTo(6_000L);
        assertThat(PricingConfig.microsToAmount(micros)).isEqualByComparingTo("0.006000");
        assertThat(PricingConfig.amountToMicros(0.08)).isEqualTo(80_000L);
        assertThat(PricingConfig.FREE.calculateCostMicros(new TokenUsage(100, 200, 300, false))).isZero();
    }

    @Test
    void shouldRejectNegativeRatesOrAmounts() {
        assertThatThrownBy(() -> new PricingConfig(new BigDecimal("-0.1"), BigDecimal.ZERO, "USD"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PricingConfig.amountToMicros(-1.0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldComputeConservativeCostWhenOnlyTotalTokensProvided() {
        PricingConfig pricing = new PricingConfig(new BigDecimal("1.50"), new BigDecimal("6.00"), "USD");
        long micros = pricing.calculateCostMicros(new TokenUsage(0, 0, 1_000, false));
        assertThat(micros).isEqualTo(6_000L);
    }
}
