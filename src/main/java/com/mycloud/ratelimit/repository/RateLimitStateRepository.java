package com.mycloud.ratelimit.repository;

import java.util.Optional;

/**
 * Repository abstraction for rate limit bucket state.
 *
 * <p>Decouples the {@code RateLimiter} from the underlying storage mechanism,
 * enabling in-memory, distributed-cache, or any other backend implementation.
 *
 * <p>Implementations must be thread-safe.
 */
public interface RateLimitStateRepository {

    /**
     * Retrieves the serialized bucket state for the given key.
     *
     * @param key composite key identifying the rate-limited entity and level
     * @return the stored state, or empty if no state exists yet
     */
    Optional<BucketState> get(String key);

    /**
     * Persists the bucket state for the given key.
     *
     * @param key   composite key identifying the rate-limited entity and level
     * @param state the bucket state to store
     */
    void put(String key, BucketState state);

    /**
     * Removes the bucket state for the given key.
     *
     * @param key composite key identifying the rate-limited entity and level
     */
    void remove(String key);

    /**
     * Immutable snapshot of a bucket's state, shared across strategy implementations.
     *
     * @param tokens        current token count (TokenBucket) or fill level (LeakyBucket)
     * @param lastUpdatedMs epoch millis of the last state update
     */
    record BucketState(double tokens, long lastUpdatedMs) {
    }
}
