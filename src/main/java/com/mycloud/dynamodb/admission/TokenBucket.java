package com.mycloud.dynamodb.admission;

/**
 * Thread-safe token bucket for rate limiting with burst capacity support.
 *
 * <p>Supports accumulating unused capacity for up to {@code burstWindowSeconds} seconds,
 * enabling absorption of temporary traffic spikes (Requisito 8.4).
 */
public class TokenBucket {

    private final double maxTokensPerSecond;
    private final double maxTokens;

    private double currentTokens;
    private long lastRefillTimestampMs;

    /**
     * Creates a TokenBucket with a 300-second burst window (5 minutes).
     *
     * @param maxTokensPerSecond the sustained token refill rate
     */
    public TokenBucket(double maxTokensPerSecond) {
        this(maxTokensPerSecond, 300L);
    }

    /**
     * Creates a TokenBucket with a configurable burst window.
     *
     * @param maxTokensPerSecond  the sustained token refill rate
     * @param burstWindowSeconds  maximum seconds of capacity to accumulate
     */
    public TokenBucket(double maxTokensPerSecond, long burstWindowSeconds) {
        if (maxTokensPerSecond <= 0) {
            throw new IllegalArgumentException("maxTokensPerSecond must be positive");
        }
        if (burstWindowSeconds <= 0) {
            throw new IllegalArgumentException("burstWindowSeconds must be positive");
        }
        this.maxTokensPerSecond = maxTokensPerSecond;
        this.maxTokens = maxTokensPerSecond * burstWindowSeconds;
        this.currentTokens = maxTokens;
        this.lastRefillTimestampMs = System.currentTimeMillis();
    }

    /**
     * Attempts to consume the given number of tokens.
     *
     * @param tokens number of tokens to consume
     * @return {@code true} if tokens were available and consumed; {@code false} otherwise
     */
    public synchronized boolean tryConsume(double tokens) {
        if (currentTokens >= tokens) {
            currentTokens -= tokens;
            return true;
        }
        return false;
    }

    /**
     * Adds tokens up to the burst capacity ceiling.
     *
     * @param tokens number of tokens to add
     */
    public synchronized void refill(double tokens) {
        currentTokens = Math.min(maxTokens, currentTokens + tokens);
    }

    /**
     * Returns the current number of available tokens.
     *
     * @return available tokens
     */
    public synchronized double availableTokens() {
        return currentTokens;
    }

    /**
     * Refills the bucket based on elapsed time since the last refill.
     *
     * <p>Calculates tokens to add using the elapsed time and {@code maxTokensPerSecond},
     * then delegates to {@link #refill(double)}.
     *
     * @param currentTimeMs current time in milliseconds
     */
    public synchronized void refillBasedOnTime(long currentTimeMs) {
        long elapsedMs = currentTimeMs - lastRefillTimestampMs;
        if (elapsedMs > 0) {
            double tokensToAdd = (elapsedMs / 1000.0) * maxTokensPerSecond;
            refill(tokensToAdd);
            lastRefillTimestampMs = currentTimeMs;
        }
    }
}
