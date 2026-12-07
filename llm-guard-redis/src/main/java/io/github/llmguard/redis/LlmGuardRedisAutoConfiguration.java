package io.github.llmguard.redis;

import io.github.llmguard.core.quota.TokenQuotaStore;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Auto-configuration replacing the default in-memory {@link TokenQuotaStore} with {@link RedisTokenQuotaStore}.
 */
@AutoConfiguration(
        beforeName = "io.github.llmguard.autoconfigure.LlmGuardAutoConfiguration",
        afterName = "org.springframework.boot.autoconfigure.data.redis.RedisAutoConfiguration"
)
@EnableConfigurationProperties(LlmGuardRedisProperties.class)
@ConditionalOnClass(StringRedisTemplate.class)
@ConditionalOnBean(StringRedisTemplate.class)
@ConditionalOnProperty(prefix = "llm.guard", name = "enabled", havingValue = "true", matchIfMissing = true)
public class LlmGuardRedisAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(TokenQuotaStore.class)
    @ConditionalOnProperty(prefix = "llm.guard.redis", name = "enabled", havingValue = "true", matchIfMissing = true)
    public TokenQuotaStore redisTokenQuotaStore(
            StringRedisTemplate stringRedisTemplate,
            LlmGuardRedisProperties properties
    ) {
        return new RedisTokenQuotaStore(stringRedisTemplate, properties.getKeyPrefix());
    }
}
