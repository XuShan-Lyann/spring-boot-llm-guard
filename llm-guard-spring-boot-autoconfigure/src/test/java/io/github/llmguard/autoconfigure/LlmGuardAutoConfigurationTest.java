package io.github.llmguard.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.llmguard.autoconfigure.aspect.LlmBudgetLimitAspect;
import io.github.llmguard.autoconfigure.aspect.LlmRateLimitAspect;
import io.github.llmguard.autoconfigure.metrics.MicrometerLlmGuardMetrics;
import io.github.llmguard.core.audit.AuditLogger;
import io.github.llmguard.core.client.LlmGuardClient;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.github.llmguard.core.quota.BudgetQuotaStore;
import io.github.llmguard.core.quota.InMemoryTokenQuotaStore;
import io.github.llmguard.core.quota.QuotaStatus;
import io.github.llmguard.core.quota.TokenQuotaStore;
import io.github.llmguard.core.repair.JsonRepairEngine;
import io.github.llmguard.core.token.TokenEstimator;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.aop.AopAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

class LlmGuardAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class,
                    AopAutoConfiguration.class,
                    LlmGuardMetricsAutoConfiguration.class,
                    LlmGuardAutoConfiguration.class
            ));

    @Test
    void shouldLoadDefaultBeansWhenEnabled() {
        contextRunner
                .withPropertyValues(
                        "llm.guard.providers[0].name=primary",
                        "llm.guard.providers[0].base-url=http://localhost:8080/v1",
                        "llm.guard.providers[0].api-key=test-key",
                        "llm.guard.providers[0].model=gpt-4o-mini"
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(LlmGuardClient.class);
                    assertThat(context).hasSingleBean(TokenQuotaStore.class);
                    assertThat(context.getBean(TokenQuotaStore.class)).isInstanceOf(InMemoryTokenQuotaStore.class);
                    assertThat(context).hasSingleBean(BudgetQuotaStore.class);
                    assertThat(context).hasSingleBean(JsonRepairEngine.class);
                    assertThat(context).hasSingleBean(AuditLogger.class);
                    assertThat(context).hasSingleBean(TokenEstimator.class);
                    assertThat(context).hasSingleBean(LlmGuardMetrics.class);
                    assertThat(context.getBean(LlmGuardMetrics.class)).isSameAs(LlmGuardMetrics.NOOP);
                    assertThat(context).hasSingleBean(LlmRateLimitAspect.class);
                    assertThat(context).hasSingleBean(LlmBudgetLimitAspect.class);
                });
    }

    @Test
    void shouldRegisterMicrometerMetricsWhenMeterRegistryPresentAndRespectOptOut() {
        contextRunner
                .withUserConfiguration(MeterRegistryConfig.class)
                .run(context -> assertThat(context.getBean(LlmGuardMetrics.class))
                        .isInstanceOf(MicrometerLlmGuardMetrics.class));

        contextRunner
                .withUserConfiguration(MeterRegistryConfig.class)
                .withPropertyValues("llm.guard.metrics.enabled=false")
                .run(context -> assertThat(context.getBean(LlmGuardMetrics.class))
                        .isSameAs(LlmGuardMetrics.NOOP));
    }

    @Test
    void shouldNotLoadBeansWhenDisabled() {
        contextRunner
                .withPropertyValues("llm.guard.enabled=false")
                .run(context -> {
                    assertThat(context).doesNotHaveBean(LlmGuardClient.class);
                    assertThat(context).doesNotHaveBean(TokenQuotaStore.class);
                    assertThat(context).doesNotHaveBean(JsonRepairEngine.class);
                    assertThat(context).doesNotHaveBean(AuditLogger.class);
                    assertThat(context).doesNotHaveBean(LlmRateLimitAspect.class);
                });
    }

    @Test
    void shouldAllowCustomBeanOverrides() {
        contextRunner
                .withUserConfiguration(CustomBeansConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(TokenQuotaStore.class);
                    assertThat(context.getBean(TokenQuotaStore.class))
                            .isNotInstanceOf(InMemoryTokenQuotaStore.class);
                    assertThat(context).hasSingleBean(AuditLogger.class);
                });
    }

    @Configuration
    static class MeterRegistryConfig {
        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }
    }

    @Configuration
    static class CustomBeansConfig {
        @Bean
        TokenQuotaStore customQuotaStore() {
            return new TokenQuotaStore() {
                @Override
                public QuotaStatus check(String key, long maxTokens, long windowSeconds) {
                    return new QuotaStatus(true, 0, maxTokens, maxTokens, windowSeconds);
                }

                @Override
                public long consume(String key, long tokens, long windowSeconds) {
                    return tokens;
                }

                @Override
                public void reset(String key) {
                }
            };
        }

        @Bean
        AuditLogger customAuditLogger() {
            return record -> {};
        }
    }
}
