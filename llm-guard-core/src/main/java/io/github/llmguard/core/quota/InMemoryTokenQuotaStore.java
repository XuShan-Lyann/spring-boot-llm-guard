package io.github.llmguard.core.quota;

import java.time.Clock;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe fixed-window in-memory {@link TokenQuotaStore} with lazy expired-key eviction.
 */
public class InMemoryTokenQuotaStore implements TokenQuotaStore {

    private static final long EVICTION_WRITE_MASK = 1023L;

    private final Clock clock;
    private final ConcurrentHashMap<String, WindowBucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong writeCounter = new AtomicLong();

    public InMemoryTokenQuotaStore() {
        this(Clock.systemUTC());
    }

    public InMemoryTokenQuotaStore(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public QuotaStatus check(String key, long maxTokens, long windowSeconds) {
        validateKeyAndWindow(key, windowSeconds);
        if (maxTokens <= 0) {
            throw new IllegalArgumentException("maxTokens must be > 0");
        }
        long nowSec = clock.instant().getEpochSecond();
        WindowBucket bucket = buckets.get(key);
        if (bucket == null || isExpired(bucket, nowSec)) {
            return new QuotaStatus(true, 0L, maxTokens, maxTokens, windowSeconds);
        }
        long used = bucket.consumedTokens.get();
        long elapsed = Math.max(0L, nowSec - bucket.windowStartEpochSec);
        long resetAfter = Math.max(1L, bucket.windowSeconds - elapsed);
        boolean allowed = used < maxTokens;
        long remaining = Math.max(0L, maxTokens - used);
        return new QuotaStatus(allowed, used, maxTokens, remaining, resetAfter);
    }

    @Override
    public long consume(String key, long tokens, long windowSeconds) {
        validateKeyAndWindow(key, windowSeconds);
        if (tokens <= 0) {
            throw new IllegalArgumentException("tokens must be > 0");
        }
        long nowSec = clock.instant().getEpochSecond();
        long[] updatedTotal = new long[1];
        buckets.compute(key, (k, existing) -> {
            if (existing == null || isExpired(existing, nowSec)) {
                updatedTotal[0] = tokens;
                return new WindowBucket(nowSec, windowSeconds, tokens);
            }
            updatedTotal[0] = existing.consumedTokens.addAndGet(tokens);
            return existing;
        });
        if ((writeCounter.incrementAndGet() & EVICTION_WRITE_MASK) == 0L) {
            evictExpired(nowSec);
        }
        return updatedTotal[0];
    }

    @Override
    public void reset(String key) {
        if (key != null) {
            buckets.remove(key);
        }
    }

    private void evictExpired(long nowSec) {
        buckets.entrySet().removeIf(entry -> isExpired(entry.getValue(), nowSec));
    }

    private static boolean isExpired(WindowBucket bucket, long nowSec) {
        return nowSec - bucket.windowStartEpochSec >= bucket.windowSeconds;
    }

    private static void validateKeyAndWindow(String key, long windowSeconds) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("quota key must not be blank");
        }
        if (windowSeconds <= 0) {
            throw new IllegalArgumentException("windowSeconds must be > 0");
        }
    }

    private static final class WindowBucket {
        private final long windowStartEpochSec;
        private final long windowSeconds;
        private final AtomicLong consumedTokens;

        WindowBucket(long windowStartEpochSec, long windowSeconds, long initialTokens) {
            this.windowStartEpochSec = windowStartEpochSec;
            this.windowSeconds = windowSeconds;
            this.consumedTokens = new AtomicLong(initialTokens);
        }
    }
}
