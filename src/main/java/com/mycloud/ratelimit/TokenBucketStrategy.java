package com.mycloud.ratelimit;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Token Bucket rate limiting strategy.
 *
 * <p>Each bucket starts full (capacity C tokens). Tokens are consumed on each request
 * and refilled at rate R tokens/second up to capacity C. Bursts up to C are allowed.
 *
 * <p>All bucket state mutations are performed atomically via {@link ConcurrentHashMap#compute}.
 */
public class TokenBucketStrategy implements RateLimitStrategy {

    private final int capacity;
    private final double refillRate; // tokens per second
    private final ConcurrentHashMap<String, TokenBucketState> buckets;

    public TokenBucketStrategy(int capacity, double refillRate) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        if (refillRate <= 0) {
            throw new IllegalArgumentException("Refill rate must be positive");
        }
        this.capacity = capacity;
        this.refillRate = refillRate;
        this.buckets = new ConcurrentHashMap<>();
    }

    @Override
    public RateLimitResult tryConsume(String key, int tokens) {
        long now = System.currentTimeMillis();
        RateLimitResult[] result = new RateLimitResult[1];

        buckets.compute(key, (k, state) -> {
            if (state == null) {
                // Req 4.9: bucket initialized with exactly C tokens
                state = new TokenBucketState(capacity, now);
            }

            double refilled = refillTokens(state, now);
            double available = Math.min(capacity, state.tokens() + refilled);

            if (available >= tokens) {
                double remaining = available - tokens;
                long resetAt = computeResetAt(remaining, now);
                result[0] = new RateLimitResult(true, capacity, (int) remaining, resetAt);
                return new TokenBucketState(remaining, now);
            } else {
                long resetAt = computeResetAt(available, now);
                result[0] = new RateLimitResult(false, capacity, (int) available, resetAt);
                return new TokenBucketState(available, state.lastRefillTime());
            }
        });

        return result[0];
    }

    @Override
    public void reset(String key) {
        buckets.remove(key);
    }

    // --- private helpers ---

    private double refillTokens(TokenBucketState state, long nowMs) {
        double elapsedSeconds = (nowMs - state.lastRefillTime()) / 1000.0;
        // Req 4.11: replenish min(R * T, C - current) tokens
        return Math.max(0, elapsedSeconds * refillRate);
    }

    private long computeResetAt(double currentTokens, long nowMs) {
        double tokensNeeded = capacity - currentTokens;
        if (tokensNeeded <= 0) {
            return nowMs;
        }
        long msToFull = (long) ((tokensNeeded / refillRate) * 1000);
        return nowMs + msToFull;
    }

    /** Immutable snapshot of a single token bucket's state. */
    private record TokenBucketState(double tokens, long lastRefillTime) {
    }
}
