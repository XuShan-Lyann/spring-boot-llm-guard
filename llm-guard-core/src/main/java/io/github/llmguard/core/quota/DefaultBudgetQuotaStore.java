package io.github.llmguard.core.quota;

import java.util.Locale;
import java.util.Objects;

/**
 * {@link BudgetQuotaStore} backed by a {@link TokenQuotaStore} using currency-namespaced keys.
 */
public class DefaultBudgetQuotaStore implements BudgetQuotaStore {

    private final TokenQuotaStore delegate;

    public DefaultBudgetQuotaStore(TokenQuotaStore delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate TokenQuotaStore must not be null");
    }

    @Override
    public QuotaStatus check(String key, long maxBudgetMicros, String currency, long windowSeconds) {
        return delegate.check(namespacedKey(key, currency), maxBudgetMicros, windowSeconds);
    }

    @Override
    public long consume(String key, long costMicros, String currency, long windowSeconds) {
        return delegate.consume(namespacedKey(key, currency), costMicros, windowSeconds);
    }

    @Override
    public void reset(String key, String currency) {
        if (key != null && !key.isBlank()) {
            delegate.reset(namespacedKey(key, currency));
        }
    }

    static String namespacedKey(String key, String currency) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("budget key must not be blank");
        }
        String normalizedCurrency = (currency == null || currency.isBlank())
                ? "USD"
                : currency.trim().toUpperCase(Locale.ROOT);
        return "budget:" + normalizedCurrency + ":" + key;
    }
}
