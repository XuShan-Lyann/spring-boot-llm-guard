package io.github.llmguard.core.quota;

/**
 * SPI for monetary budget quota tracking in micro-units (1 currency unit = 1,000,000 micros).
 */
public interface BudgetQuotaStore {

    QuotaStatus check(String key, long maxBudgetMicros, String currency, long windowSeconds);

    long consume(String key, long costMicros, String currency, long windowSeconds);

    void reset(String key, String currency);
}
