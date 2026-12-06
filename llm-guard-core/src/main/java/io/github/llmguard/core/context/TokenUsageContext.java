package io.github.llmguard.core.context;

import io.github.llmguard.core.model.TokenUsage;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * ThreadLocal stack tracking token usage across nested {@code @LlmRateLimit} calls.
 */
public final class TokenUsageContext {

    private static final ThreadLocal<Deque<MutableUsage>> CONTEXT = new ThreadLocal<>();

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
        if (usage == null) {
            return;
        }
        Deque<MutableUsage> stack = CONTEXT.get();
        if (stack == null || stack.isEmpty()) {
            return;
        }
        stack.peek().add(usage);
    }

    /**
     * Pops the active frame, merges its totals into any enclosing frame, and clears the ThreadLocal when empty.
     */
    public static TokenUsage exit() {
        Deque<MutableUsage> stack = CONTEXT.get();
        if (stack == null || stack.isEmpty()) {
            CONTEXT.remove();
            return TokenUsage.ZERO;
        }
        TokenUsage popped = stack.pop().toImmutable();
        if (stack.isEmpty()) {
            CONTEXT.remove();
        } else {
            stack.peek().add(popped);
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

        void add(TokenUsage usage) {
            this.promptTokens += usage.promptTokens();
            this.completionTokens += usage.completionTokens();
            this.totalTokens += usage.totalTokens();
            this.estimated = this.estimated || usage.estimated();
        }

        TokenUsage toImmutable() {
            return new TokenUsage(promptTokens, completionTokens, totalTokens, estimated);
        }
    }
}
