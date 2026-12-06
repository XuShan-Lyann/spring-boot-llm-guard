package io.github.llmguard.autoconfigure.properties;

import io.github.llmguard.core.config.AuditConfig;
import io.github.llmguard.core.config.ProviderConfig;
import io.github.llmguard.core.config.RepairConfig;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Spring Boot configuration properties bound under {@code llm.guard}.
 */
@ConfigurationProperties(prefix = "llm.guard")
public class LlmGuardProperties {

    private boolean enabled = true;
    private List<ProviderProperties> providers = new ArrayList<>();
    private RepairProperties repair = new RepairProperties();
    private AuditProperties audit = new AuditProperties();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<ProviderProperties> getProviders() {
        return providers;
    }

    public void setProviders(List<ProviderProperties> providers) {
        this.providers = providers == null ? new ArrayList<>() : providers;
    }

    public RepairProperties getRepair() {
        return repair;
    }

    public void setRepair(RepairProperties repair) {
        this.repair = repair == null ? new RepairProperties() : repair;
    }

    public AuditProperties getAudit() {
        return audit;
    }

    public void setAudit(AuditProperties audit) {
        this.audit = audit == null ? new AuditProperties() : audit;
    }

    public List<ProviderConfig> toProviderConfigs() {
        return providers.stream().map(ProviderProperties::toProviderConfig).toList();
    }

    public RepairConfig toRepairConfig() {
        return repair.toRepairConfig();
    }

    public AuditConfig toAuditConfig() {
        return audit.toAuditConfig();
    }

    public static class ProviderProperties {
        private String name;
        private String baseUrl;
        private String apiKey;
        private String model;
        private long timeoutMs = 15_000L;

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        public String getApiKey() {
            return apiKey;
        }

        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        public String getModel() {
            return model;
        }

        public void setModel(String model) {
            this.model = model;
        }

        public long getTimeoutMs() {
            return timeoutMs;
        }

        public void setTimeoutMs(long timeoutMs) {
            this.timeoutMs = timeoutMs;
        }

        public ProviderConfig toProviderConfig() {
            return new ProviderConfig(name, baseUrl, apiKey, model, timeoutMs);
        }
    }

    public static class RepairProperties {
        private boolean enabled = true;
        private int maxRetries = 2;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public int getMaxRetries() {
            return maxRetries;
        }

        public void setMaxRetries(int maxRetries) {
            this.maxRetries = maxRetries;
        }

        public RepairConfig toRepairConfig() {
            return new RepairConfig(enabled, maxRetries);
        }
    }

    public static class AuditProperties {
        private boolean enabled = true;
        private boolean logPayload = false;
        private int maxPayloadLength = 500;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public boolean isLogPayload() {
            return logPayload;
        }

        public void setLogPayload(boolean logPayload) {
            this.logPayload = logPayload;
        }

        public int getMaxPayloadLength() {
            return maxPayloadLength;
        }

        public void setMaxPayloadLength(int maxPayloadLength) {
            this.maxPayloadLength = maxPayloadLength;
        }

        public AuditConfig toAuditConfig() {
            return new AuditConfig(enabled, logPayload, maxPayloadLength);
        }
    }
}
