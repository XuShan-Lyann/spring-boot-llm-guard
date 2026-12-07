package io.github.llmguard.autoconfigure;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.llmguard.autoconfigure.aspect.LlmBudgetLimitAspect;
import io.github.llmguard.autoconfigure.aspect.LlmRateLimitAspect;
import io.github.llmguard.autoconfigure.properties.LlmGuardProperties;
import io.github.llmguard.core.audit.AuditLogger;
import io.github.llmguard.core.audit.Slf4jAuditLogger;
import io.github.llmguard.core.client.DefaultLlmGuardClient;
import io.github.llmguard.core.client.LlmGuardClient;
import io.github.llmguard.core.config.ProviderConfig;
import io.github.llmguard.core.metrics.LlmGuardMetrics;
import io.github.llmguard.core.quota.BudgetQuotaStore;
import io.github.llmguard.core.quota.DefaultBudgetQuotaStore;
import io.github.llmguard.core.quota.InMemoryTokenQuotaStore;
import io.github.llmguard.core.quota.TokenQuotaStore;
import io.github.llmguard.core.repair.DefaultJsonRepairEngine;
import io.github.llmguard.core.repair.JsonRepairEngine;
import io.github.llmguard.core.token.SimpleTokenEstimator;
import io.github.llmguard.core.token.TokenEstimator;
import java.util.List;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

/**
 * Spring Boot auto-configuration for {@code spring-boot-llm-guard}.
 */
@AutoConfiguration
@EnableConfigurationProperties(LlmGuardProperties.class)
@ConditionalOnProperty(prefix = "llm.guard", name = "enabled", havingValue = "true", matchIfMissing = true)
public class LlmGuardAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(LlmGuardAutoConfiguration.class);

    @Bean
    @ConditionalOnMissingBean
    public TokenQuotaStore tokenQuotaStore() {
        return new InMemoryTokenQuotaStore();
    }

    @Bean
    @ConditionalOnMissingBean
    public BudgetQuotaStore budgetQuotaStore(TokenQuotaStore tokenQuotaStore) {
        return new DefaultBudgetQuotaStore(tokenQuotaStore);
    }

    @Bean
    @ConditionalOnMissingBean
    public TokenEstimator tokenEstimator() {
        return new SimpleTokenEstimator();
    }

    @Bean
    @ConditionalOnMissingBean
    public AuditLogger auditLogger(LlmGuardProperties properties) {
        return new Slf4jAuditLogger(properties.toAuditConfig());
    }

    @Bean
    @ConditionalOnMissingBean
    public LlmGuardMetrics llmGuardMetrics() {
        return LlmGuardMetrics.NOOP;
    }

    @Bean
    @ConditionalOnMissingBean
    public JsonRepairEngine jsonRepairEngine(
            ObjectProvider<ObjectMapper> objectMapperProvider,
            LlmGuardProperties properties
    ) {
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        return new DefaultJsonRepairEngine(objectMapper, properties.toRepairConfig());
    }

    @Bean
    @ConditionalOnMissingBean
    public LlmGuardClient llmGuardClient(
            LlmGuardProperties properties,
            ObjectProvider<ObjectMapper> objectMapperProvider,
            JsonRepairEngine jsonRepairEngine,
            TokenEstimator tokenEstimator,
            AuditLogger auditLogger,
            LlmGuardMetrics metrics
    ) {
        List<ProviderConfig> providerConfigs = properties.toProviderConfigs();
        if (providerConfigs.isEmpty()) {
            log.warn("llm.guard.enabled is true, but no providers are configured under 'llm.guard.providers'. "
                    + "Calls to LlmGuardClient will fail until at least one provider is configured.");
        }
        ObjectMapper objectMapper = objectMapperProvider.getIfAvailable(ObjectMapper::new);
        return new DefaultLlmGuardClient(
                providerConfigs,
                objectMapper,
                jsonRepairEngine,
                tokenEstimator,
                auditLogger,
                properties.toAuditConfig(),
                metrics
        );
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(Aspect.class)
    public LlmRateLimitAspect llmRateLimitAspect(
            TokenQuotaStore tokenQuotaStore,
            AuditLogger auditLogger,
            LlmGuardMetrics metrics
    ) {
        return new LlmRateLimitAspect(tokenQuotaStore, auditLogger, metrics);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnClass(Aspect.class)
    public LlmBudgetLimitAspect llmBudgetLimitAspect(
            BudgetQuotaStore budgetQuotaStore,
            AuditLogger auditLogger,
            LlmGuardMetrics metrics
    ) {
        return new LlmBudgetLimitAspect(budgetQuotaStore, auditLogger, metrics);
    }
}
