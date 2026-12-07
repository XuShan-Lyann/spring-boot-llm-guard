package io.github.llmguard.redis;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration properties for distributed Redis quota storage under {@code llm.guard.redis}.
 */
@ConfigurationProperties(prefix = "llm.guard.redis")
public class LlmGuardRedisProperties {

    private boolean enabled = true;
    private String keyPrefix = "llm:guard:quota:";

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = (keyPrefix == null || keyPrefix.isBlank()) ? "llm:guard:quota:" : keyPrefix;
    }
}
