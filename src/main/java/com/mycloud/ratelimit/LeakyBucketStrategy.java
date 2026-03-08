package com.mycloud.ratelimit;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Leaky Bucket rate limiting strategy.
 *
 * <p>Requests are accepted only if the bucket has room. The bucket "leaks" at a constant
 * rate ({@code leakRate} requests/second), freeing capacity over time. This enforces a
 * smooth, constant output rate regardless of burst patterns.
 *
 * <p>All bucket state mutations are performed atomically via {@link ConcurrentHashMap#compute}.
 */
public class LeakyBucketStrategy implements RateLimitStrategy {

    private final int capacity;
    private final double leakRate; // requests per second
    private final ConcurrentHashMap<String, LeakyBucketState> buckets;

    public LeakyBucketStrategy(int capacity, double leakRate) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        if (leakRate <= 0) {
            throw new IllegalArgumentException("Leak rate must be positive");
        }
        this.capacity = capacity;
        this.leakRate = leakRate;
        this.buckets = new ConcurrentHashMap<>();
    }

    @Override
    public RateLimitResult tryConsume(String key, int tokens) {
        long now = System.currentTimeMillis();
        RateLimitResult[] result = new RateLimitResult[1];

        buckets.compute(key, (k, state) -> {
            if (state == null) {
                state = new LeakyBucketState(0, now);
            }

            double leaked = computeLeaked(state, now);
            double currentLevel = Math.max(0, state.level() - leaked);

            if (currentLevel + tokens <= capacity) {
                double newLevel = currentLevel + tokens;
                int remaining = capacity - (int) Math.ceil(newLevel);
                long resetAt = computeResetAt(newLevel, now);
                result[0] = new RateLimitResult(true, capacity, Math.max(0, remaining), resetAt);
                return new LeakyBucketState(newLevel, now);
            } else {
                int remaining = (int) Math.max(0, capacity - Math.ceil(currentLevel));
                long resetAt = computeResetAt(currentLevel, now);
                result[0] = new RateLimitResult(false, capacity, remaining, resetAt);
                return new LeakyBucketState(currentLevel, now);
            }
        });

        return result[0];
    }

    @Override
    public void reset(String key) {
        buckets.remove(key);
    }

    // --- private helpers ---

    private double computeLeaked(LeakyBucketState state, long nowMs) {
        double elapsedSeconds = (nowMs - state.lastLeakTime()) / 1000.0;
        return Math.max(0, elapsedSeconds * leakRate);
    }

    private long computeResetAt(double currentLevel, long nowMs) {
        if (currentLevel <= 0) {
            return nowMs;
        }
        long msToEmpty = (long) ((currentLevel / leakRate) * 1000);
        return nowMs + msToEmpty;
    }

    /** Immutable snapshot of a single leaky bucket's state. */
    private record LeakyBucketState(double level, long lastLeakTime) {
    }
}
