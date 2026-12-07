package io.github.llmguard.redis;

import io.github.llmguard.core.quota.QuotaStatus;
import io.github.llmguard.core.quota.TokenQuotaStore;
import java.util.List;
import java.util.Objects;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Distributed fixed-window {@link TokenQuotaStore} backed by Redis atomic Lua scripts.
 */
public class RedisTokenQuotaStore implements TokenQuotaStore {

    public static final String DEFAULT_KEY_PREFIX = "llm:guard:quota:";

    private final StringRedisTemplate redisTemplate;
    private final String keyPrefix;
    private final DefaultRedisScript<Long> consumeScript;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> checkScript;

    public RedisTokenQuotaStore(StringRedisTemplate redisTemplate) {
        this(redisTemplate, DEFAULT_KEY_PREFIX);
    }

    public RedisTokenQuotaStore(StringRedisTemplate redisTemplate, String keyPrefix) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.keyPrefix = (keyPrefix == null || keyPrefix.isBlank()) ? DEFAULT_KEY_PREFIX : keyPrefix;

        this.consumeScript = new DefaultRedisScript<>();
        this.consumeScript.setLocation(new ClassPathResource("META-INF/scripts/llm_guard_token_consume.lua"));
        this.consumeScript.setResultType(Long.class);

        this.checkScript = new DefaultRedisScript<>();
        this.checkScript.setLocation(new ClassPathResource("META-INF/scripts/llm_guard_token_check.lua"));
        this.checkScript.setResultType(List.class);
    }

    @Override
    public QuotaStatus check(String key, long maxTokens, long windowSeconds) {
        validateKeyAndWindow(key, windowSeconds);
        if (maxTokens <= 0) {
            throw new IllegalArgumentException("maxTokens must be > 0");
        }
        String redisKey = prefixedKey(key);
        List<?> result = redisTemplate.execute(
                checkScript,
                List.of(redisKey),
                String.valueOf(windowSeconds)
        );
        if (result == null || result.size() < 2) {
            return new QuotaStatus(true, 0L, maxTokens, maxTokens, windowSeconds);
        }
        long used = toLong(result.get(0), 0L);
        long ttl = Math.max(1L, toLong(result.get(1), windowSeconds));
        boolean allowed = used < maxTokens;
        long remaining = Math.max(0L, maxTokens - used);
        return new QuotaStatus(allowed, used, maxTokens, remaining, ttl);
    }

    @Override
    public long consume(String key, long tokens, long windowSeconds) {
        validateKeyAndWindow(key, windowSeconds);
        if (tokens <= 0) {
            throw new IllegalArgumentException("tokens must be > 0");
        }
        String redisKey = prefixedKey(key);
        Long updated = redisTemplate.execute(
                consumeScript,
                List.of(redisKey),
                String.valueOf(tokens),
                String.valueOf(windowSeconds)
        );
        return updated == null ? tokens : updated;
    }

    @Override
    public void reset(String key) {
        if (key != null && !key.isBlank()) {
            redisTemplate.delete(prefixedKey(key));
        }
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    String prefixedKey(String key) {
        return keyPrefix + key;
    }

    private static long toLong(Object val, long fallback) {
        if (val instanceof Number number) {
            return number.longValue();
        }
        if (val instanceof String str) {
            try {
                return Long.parseLong(str);
            } catch (NumberFormatException ignored) {
                return fallback;
            }
        }
        return fallback;
    }

    private static void validateKeyAndWindow(String key, long windowSeconds) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("quota key must not be blank");
        }
        if (windowSeconds <= 0) {
            throw new IllegalArgumentException("windowSeconds must be > 0");
        }
    }
}
