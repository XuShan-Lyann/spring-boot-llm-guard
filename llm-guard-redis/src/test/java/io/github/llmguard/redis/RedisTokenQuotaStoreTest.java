package io.github.llmguard.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.llmguard.core.quota.QuotaStatus;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class RedisTokenQuotaStoreTest {

    @Test
    @SuppressWarnings("unchecked")
    void shouldExecuteLuaCheckConsumeAndResetWithPrefix() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        RedisTokenQuotaStore store = new RedisTokenQuotaStore(redisTemplate, "test:quota:");

        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("test:quota:u1")), eq("60")))
                .thenReturn(List.of(0L, 60L))
                .thenReturn(List.of(120L, 45L));
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("test:quota:u1")), eq("120"), eq("60")))
                .thenReturn(120L);

        QuotaStatus initial = store.check("u1", 100, 60);
        assertThat(initial.allowed()).isTrue();
        assertThat(initial.usedTokens()).isZero();
        assertThat(initial.remainingTokens()).isEqualTo(100);
        assertThat(initial.resetAfterSeconds()).isEqualTo(60);

        long total = store.consume("u1", 120, 60);
        assertThat(total).isEqualTo(120L);

        QuotaStatus blocked = store.check("u1", 100, 60);
        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.usedTokens()).isEqualTo(120L);
        assertThat(blocked.remainingTokens()).isZero();
        assertThat(blocked.resetAfterSeconds()).isEqualTo(45L);

        store.reset("u1");
        verify(redisTemplate).delete("test:quota:u1");
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldHandleNullScriptResultDefensively() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        RedisTokenQuotaStore store = new RedisTokenQuotaStore(redisTemplate);

        when(redisTemplate.execute(any(RedisScript.class), anyList(), any())).thenReturn(null);

        QuotaStatus status = store.check("k1", 500, 30);
        assertThat(status.allowed()).isTrue();
        assertThat(status.remainingTokens()).isEqualTo(500);
    }
}
