package io.github.llmguard.core.context;

import io.github.llmguard.core.model.TokenUsage;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * ThreadLocal stack tracking token usage and monetary cost across nested
 * {@code @LlmRateLimit} / {@code @LlmBudgetLimit} calls.
 */
public final class TokenUsageContext {

    private static final ThreadLocal<Deque<MutableUsage>> CONTEXT = new ThreadLocal<>();

    public record UsageSnapshot(TokenUsage tokenUsage, long costMicros) {
        public static final UsageSnapshot ZERO = new UsageSnapshot(TokenUsage.ZERO, 0L);

        public UsageSnapshot {
            tokenUsage = tokenUsage == null ? TokenUsage.ZERO : tokenUsage;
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
        record(usage, 0L);
    }

    /**
     * Adds token usage and monetary cost (in micro-units) to the active top frame.
     */
    public static void record(TokenUsage usage, long costMicros) {
        if (usage == null && costMicros <= 0L) {
            return;
        }
        Deque<MutableUsage> stack = CONTEXT.get();
        if (stack == null || stack.isEmpty()) {
            return;
        }
        stack.peek().add(usage, Math.max(0L, costMicros));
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
            parent.add(popped.tokenUsage(), popped.costMicros());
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

    private static final class MutableUsage {
        private long promptTokens;
        private long completionTokens;
        private long totalTokens;
        private boolean estimated;
        private long costMicros;

        void add(TokenUsage usage, long costMicros) {
            if (usage != null) {
                this.promptTokens += usage.promptTokens();
                this.completionTokens += usage.completionTokens();
                this.totalTokens += usage.totalTokens();
                this.estimated = this.estimated || usage.estimated();
            }
            if (costMicros > 0L) {
                this.costMicros += costMicros;
            }
        }

        UsageSnapshot toSnapshot() {
            return new UsageSnapshot(
                    new TokenUsage(promptTokens, completionTokens, totalTokens, estimated),
                    costMicros
            );
        }
    }
}
