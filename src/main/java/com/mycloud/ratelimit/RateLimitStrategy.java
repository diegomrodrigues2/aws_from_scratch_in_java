package com.mycloud.ratelimit;

/**
 * Strategy interface for rate limiting algorithms (Strategy Pattern).
 * Implementations include TokenBucket and LeakyBucket.
 */
public interface RateLimitStrategy {

    /**
     * Attempts to consume {@code tokens} from the bucket identified by {@code key}.
     *
     * @param key    unique identifier for the rate-limited entity (e.g. userId, accountId)
     * @param tokens number of tokens to consume (typically 1 per request)
     * @return result indicating whether the request is allowed and current bucket state
     */
    RateLimitResult tryConsume(String key, int tokens);

    /**
     * Resets the bucket state for the given key, removing all tracking data.
     *
     * @param key unique identifier for the rate-limited entity
     */
    void reset(String key);
}
