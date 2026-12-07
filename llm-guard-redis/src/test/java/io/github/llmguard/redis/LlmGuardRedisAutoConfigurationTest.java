package io.github.llmguard.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import io.github.llmguard.autoconfigure.LlmGuardAutoConfiguration;
import io.github.llmguard.core.quota.InMemoryTokenQuotaStore;
import io.github.llmguard.core.quota.TokenQuotaStore;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

class LlmGuardRedisAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    JacksonAutoConfiguration.class,
                    LlmGuardRedisAutoConfiguration.class,
                    LlmGuardAutoConfiguration.class
            ));

    @Test
    void shouldOverrideInMemoryStoreWhenStringRedisTemplateIsPresent() {
        contextRunner
                .withUserConfiguration(RedisTemplateConfig.class)
                .withPropertyValues("llm.guard.redis.key-prefix=custom:prefix:")
                .run(context -> {
                    assertThat(context).hasSingleBean(TokenQuotaStore.class);
                    TokenQuotaStore store = context.getBean(TokenQuotaStore.class);
                    assertThat(store).isInstanceOf(RedisTokenQuotaStore.class);
                    assertThat(((RedisTokenQuotaStore) store).getKeyPrefix()).isEqualTo("custom:prefix:");
                });
    }

    @Test
    void shouldFallbackToInMemoryStoreWhenRedisDisabledOrAbsent() {
        contextRunner
                .withUserConfiguration(RedisTemplateConfig.class)
                .withPropertyValues("llm.guard.redis.enabled=false")
                .run(context -> assertThat(context.getBean(TokenQuotaStore.class))
                        .isInstanceOf(InMemoryTokenQuotaStore.class));

        contextRunner
                .run(context -> assertThat(context.getBean(TokenQuotaStore.class))
                        .isInstanceOf(InMemoryTokenQuotaStore.class));
    }

    @Configuration
    static class RedisTemplateConfig {
        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }
    }
}
