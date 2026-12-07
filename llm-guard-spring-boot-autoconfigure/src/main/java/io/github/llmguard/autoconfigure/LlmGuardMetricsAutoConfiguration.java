package io.github.llmguard.autoconfigure;

import io.github.llmguard.autoconfigure.metrics.MicrometerLlmGuardMetrics;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

/**
 * Micrometer auto-configuration registering {@link MicrometerLlmGuardMetrics} when a {@link MeterRegistry} is present.
 */
@AutoConfiguration(
        before = LlmGuardAutoConfiguration.class,
        afterName = {
                "org.springframework.boot.actuate.autoconfigure.metrics.MetricsAutoConfiguration",
                "org.springframework.boot.actuate.autoconfigure.metrics.CompositeMeterRegistryAutoConfiguration",
                "org.springframework.boot.actuate.autoconfigure.metrics.export.simple.SimpleMetricsExportAutoConfiguration"
        }
)
@ConditionalOnClass(MeterRegistry.class)
@ConditionalOnBean(MeterRegistry.class)
@ConditionalOnProperty(prefix = "llm.guard", name = "enabled", havingValue = "true", matchIfMissing = true)
public class LlmGuardMetricsAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(LlmGuardMetrics.class)
    @ConditionalOnProperty(prefix = "llm.guard.metrics", name = "enabled", havingValue = "true", matchIfMissing = true)
    public LlmGuardMetrics micrometerLlmGuardMetrics(MeterRegistry meterRegistry) {
        return new MicrometerLlmGuardMetrics(meterRegistry);
    }
}
