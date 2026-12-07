package io.github.llmguard.autoconfigure.aspect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.reflect.MethodSignature;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

class SpelKeyResolverTest {

    private final SpelKeyResolver resolver = new SpelKeyResolver();

    @Test
    void shouldResolveLiteralsParametersNestedPropertiesAndPositionalVars() throws Exception {
        SampleTarget target = new SampleTarget();
        Method method = SampleTarget.class.getMethod("handle", String.class, TenantReq.class);
        ProceedingJoinPoint joinPoint = mockJoinPoint(target, method, new Object[]{"u-42", new TenantReq("t-9")});

        assertThat(resolver.resolve(joinPoint, "'global'", "@LlmRateLimit")).isEqualTo("global");
        assertThat(resolver.resolve(joinPoint, "#userId", "@LlmRateLimit")).isEqualTo("u-42");
        assertThat(resolver.resolve(joinPoint, "'tenant:' + #req.tenantId", "@LlmRateLimit")).isEqualTo("tenant:t-9");
        assertThat(resolver.resolve(joinPoint, "#p0", "@LlmRateLimit")).isEqualTo("u-42");
        assertThat(resolver.resolve(joinPoint, "#a1.tenantId", "@LlmRateLimit")).isEqualTo("t-9");
    }

    @Test
    void shouldRejectTypeReferenceAndWrapSpelErrorsWithContext() throws Exception {
        SampleTarget target = new SampleTarget();
        Method method = SampleTarget.class.getMethod("handle", String.class, TenantReq.class);
        ProceedingJoinPoint joinPoint = mockJoinPoint(target, method, new Object[]{"u-42", new TenantReq("t-9")});

        assertThatThrownBy(() -> resolver.resolve(joinPoint, "T(java.lang.Runtime).getRuntime()", "@LlmRateLimit"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("@LlmRateLimit")
                .hasMessageContaining("handle");
    }

    private static ProceedingJoinPoint mockJoinPoint(Object target, Method method, Object[] args) {
        ProceedingJoinPoint joinPoint = Mockito.mock(ProceedingJoinPoint.class);
        MethodSignature signature = Mockito.mock(MethodSignature.class);
        Mockito.when(signature.getMethod()).thenReturn(method);
        Mockito.when(joinPoint.getSignature()).thenReturn(signature);
        Mockito.when(joinPoint.getTarget()).thenReturn(target);
        Mockito.when(joinPoint.getArgs()).thenReturn(args);
        return joinPoint;
    }

    record TenantReq(String tenantId) {}

    static class SampleTarget {
        public void handle(String userId, TenantReq req) {
        }
    }
}
