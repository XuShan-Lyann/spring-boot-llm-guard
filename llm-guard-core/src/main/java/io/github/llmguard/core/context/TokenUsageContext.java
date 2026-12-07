package io.github.llmguard.core.context;

import io.github.llmguard.core.model.TokenUsage;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * ThreadLocal stack tracking token usage and per-currency monetary cost across nested
 * {@code @LlmRateLimit} / {@code @LlmBudgetLimit} calls.
 */
public final class TokenUsageContext {

    private static final ThreadLocal<Deque<MutableUsage>> CONTEXT = new ThreadLocal<>();

    public record UsageSnapshot(
            TokenUsage tokenUsage,
            long costMicros,
            Map<String, Long> costMicrosByCurrency
    ) {
        public static final UsageSnapshot ZERO = new UsageSnapshot(TokenUsage.ZERO, 0L, Map.of());

        public UsageSnapshot {
            tokenUsage = tokenUsage == null ? TokenUsage.ZERO : tokenUsage;
            costMicrosByCurrency = costMicrosByCurrency == null ? Map.of() : Map.copyOf(costMicrosByCurrency);
        }

        public UsageSnapshot(TokenUsage tokenUsage, long costMicros) {
            this(tokenUsage, costMicros, costMicros > 0L ? Map.of("USD", costMicros) : Map.of());
        }

        public long costMicrosForCurrency(String currency) {
            String norm = normalizeCurrency(currency);
            return costMicrosByCurrency.getOrDefault(norm, 0L);
        }
    }

    private TokenUsageContext() {
    }

    /**
     * Pushes a new usage frame onto the current thread's stack.
     */
    public static void enter() {
        Deque<MutableUsage> stack = CONTEXT.get();
        if (stack == null) {
            stack = new ArrayDeque<>(4);
            CONTEXT.set(stack);
        }
        stack.push(new MutableUsage());
    }

    /**
     * Adds token usage to the active top frame; silently ignored if no frame is active.
     */
    public static void record(TokenUsage usage) {
        record(usage, 0L, "USD");
    }

    /**
     * Adds token usage and USD monetary cost (in micro-units) to the active top frame.
     */
    public static void record(TokenUsage usage, long costMicros) {
        record(usage, costMicros, "USD");
    }

    /**
     * Adds token usage and currency-tagged monetary cost (in micro-units) to the active top frame.
     */
    public static void record(TokenUsage usage, long costMicros, String currency) {
        if (usage == null && costMicros <= 0L) {
            return;
        }
        Deque<MutableUsage> stack = CONTEXT.get();
        if (stack == null || stack.isEmpty()) {
            return;
        }
        stack.peek().add(usage, Math.max(0L, costMicros), currency);
    }

    /**
     * Pops the active frame, merges its totals into any enclosing frame, and clears the ThreadLocal when empty.
     */
    public static TokenUsage exit() {
        return exitWithCost().tokenUsage();
    }

    /**
     * Pops the active frame returning tokens and monetary cost, propagating both to enclosing frames.
     */
    public static UsageSnapshot exitWithCost() {
        Deque<MutableUsage> stack = CONTEXT.get();
        if (stack == null || stack.isEmpty()) {
            CONTEXT.remove();
            return UsageSnapshot.ZERO;
        }
        UsageSnapshot popped = stack.pop().toSnapshot();
        if (stack.isEmpty()) {
            CONTEXT.remove();
        } else {
            MutableUsage parent = stack.peek();
            parent.addTokens(popped.tokenUsage());
            popped.costMicrosByCurrency().forEach((curr, amt) -> parent.addCost(amt, curr));
        }
        return popped;
    }

    /**
     * Returns whether the current thread currently has at least one active usage frame.
     */
    public static boolean isActive() {
        Deque<MutableUsage> stack = CONTEXT.get();
        return stack != null && !stack.isEmpty();
    }

    private static String normalizeCurrency(String currency) {
        return (currency == null || currency.isBlank())
                ? "USD"
                : currency.trim().toUpperCase(Locale.ROOT);
    }

    private static final class MutableUsage {
        private long promptTokens;
        private long completionTokens;
        private long totalTokens;
        private boolean estimated;
        private long costMicros;
        private final Map<String, Long> costByCurrency = new LinkedHashMap<>();

        void add(TokenUsage usage, long costMicros, String currency) {
            addTokens(usage);
            addCost(costMicros, currency);
        }

        void addTokens(TokenUsage usage) {
            if (usage != null) {
                this.promptTokens += usage.promptTokens();
                this.completionTokens += usage.completionTokens();
                this.totalTokens += usage.totalTokens();
                this.estimated = this.estimated || usage.estimated();
            }
        }

        void addCost(long costMicros, String currency) {
            if (costMicros > 0L) {
                this.costMicros += costMicros;
                this.costByCurrency.merge(normalizeCurrency(currency), costMicros, Long::sum);
            }
        }

        UsageSnapshot toSnapshot() {
            return new UsageSnapshot(
                    new TokenUsage(promptTokens, completionTokens, totalTokens, estimated),
                    costMicros,
                    costByCurrency
            );
        }
    }
}
