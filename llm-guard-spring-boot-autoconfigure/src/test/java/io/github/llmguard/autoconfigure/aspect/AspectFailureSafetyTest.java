package io.github.llmguard.autoconfigure.aspect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.github.llmguard.core.annotation.LlmBudgetLimit;
import io.github.llmguard.core.annotation.LlmRateLimit;
import io.github.llmguard.core.context.TokenUsageContext;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.github.llmguard.core.model.TokenUsage;
import io.github.llmguard.core.quota.BudgetQuotaStore;
import io.github.llmguard.core.quota.QuotaStatus;
import io.github.llmguard.core.quota.TokenQuotaStore;
import java.lang.reflect.Method;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.Test;

class AspectFailureSafetyTest {

    @Test
    void rateLimitAspectShouldPreserveResponseAndOriginalExceptionWhenStoreConsumeFails() throws Throwable {
        TokenQuotaStore store = mock(TokenQuotaStore.class);
        when(store.check("u1", 100L, 60L)).thenReturn(new QuotaStatus(true, 0L, 100L, 100L, 60L));
        doThrow(new RuntimeException("redis timeout")).when(store).consume("u1", 50L, 60L);

        LlmRateLimitAspect aspect = new LlmRateLimitAspect(store, rec -> {}, LlmGuardMetrics.NOOP);
        Method method = GuardedOps.class.getMethod("rateLimited", String.class);
        LlmRateLimit annotation = method.getAnnotation(LlmRateLimit.class);

        ProceedingJoinPoint okJp = mockJoinPoint(new GuardedOps(), method, new Object[]{"u1"}, () -> {
            TokenUsageContext.record(new TokenUsage(20, 30, 50, false));
            return "ok-response";
        });
        assertThat(aspect.enforceRateLimit(okJp, annotation)).isEqualTo("ok-response");
        assertThat(TokenUsageContext.isActive()).isFalse();

        ProceedingJoinPoint failingJp = mockJoinPoint(new GuardedOps(), method, new Object[]{"u1"}, () -> {
            TokenUsageContext.record(new TokenUsage(20, 30, 50, false));
            throw new IllegalStateException("business boom");
        });
        assertThatThrownBy(() -> aspect.enforceRateLimit(failingJp, annotation))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("business boom");
        assertThat(TokenUsageContext.isActive()).isFalse();
    }

    @Test
    void budgetAspectShouldSkipMismatchedCurrencyAndPreserveResponseWhenStoreConsumeFails() throws Throwable {
        BudgetQuotaStore store = mock(BudgetQuotaStore.class);
        when(store.check("u1", 100_000L, "CNY", 60L))
                .thenReturn(new QuotaStatus(true, 0L, 100_000L, 100_000L, 60L));
        when(store.check("u2", 100_000L, "CNY", 60L))
                .thenReturn(new QuotaStatus(true, 0L, 100_000L, 100_000L, 60L));
        doThrow(new RuntimeException("redis timeout")).when(store).consume("u2", 40_000L, "CNY", 60L);

        LlmBudgetLimitAspect aspect = new LlmBudgetLimitAspect(store, rec -> {}, LlmGuardMetrics.NOOP);
        Method method = GuardedOps.class.getMethod("cnyBudget", String.class);
        LlmBudgetLimit annotation = method.getAnnotation(LlmBudgetLimit.class);

        // USD cost must NOT be deducted into CNY bucket without conversion
        ProceedingJoinPoint usdJp = mockJoinPoint(new GuardedOps(), method, new Object[]{"u1"}, () -> {
            TokenUsageContext.record(new TokenUsage(10, 10, 20, false), 50_000L, "USD");
            return "usd-response";
        });
        assertThat(aspect.enforceBudgetLimit(usdJp, annotation)).isEqualTo("usd-response");
        verify(store, never()).consume(anyString(), anyLong(), anyString(), anyLong());
        assertThat(TokenUsageContext.isActive()).isFalse();

        // Matching currency consume failure must not drop successful response
        ProceedingJoinPoint cnyJp = mockJoinPoint(new GuardedOps(), method, new Object[]{"u2"}, () -> {
            TokenUsageContext.record(new TokenUsage(10, 10, 20, false), 40_000L, "CNY");
            return "cny-response";
        });
        assertThat(aspect.enforceBudgetLimit(cnyJp, annotation)).isEqualTo("cny-response");
        verify(store).consume("u2", 40_000L, "CNY", 60L);
        assertThat(TokenUsageContext.isActive()).isFalse();
    }

    @FunctionalInterface
    interface ThrowingSupplier {
        Object get() throws Throwable;
    }

    private static ProceedingJoinPoint mockJoinPoint(
            Object target,
            Method method,
            Object[] args,
            ThrowingSupplier action
    ) throws Throwable {
        ProceedingJoinPoint joinPoint = mock(ProceedingJoinPoint.class);
        MethodSignature signature = mock(MethodSignature.class);
        when(signature.getMethod()).thenReturn(method);
        when(joinPoint.getSignature()).thenReturn(signature);
        when(joinPoint.getTarget()).thenReturn(target);
        when(joinPoint.getArgs()).thenReturn(args);
        when(joinPoint.proceed()).thenAnswer(inv -> action.get());
        return joinPoint;
    }

    static class GuardedOps {
        @LlmRateLimit(key = "#userId", maxTokens = 100, windowSeconds = 60)
        public String rateLimited(String userId) {
            return "ok";
        }

        @LlmBudgetLimit(key = "#userId", maxBudget = 0.10, currency = "CNY", windowSeconds = 60)
        public String cnyBudget(String userId) {
            return "ok";
        }
    }
}
