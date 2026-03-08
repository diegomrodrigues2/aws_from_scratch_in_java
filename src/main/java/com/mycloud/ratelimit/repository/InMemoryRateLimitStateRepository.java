package com.mycloud.ratelimit.repository;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of {@link RateLimitStateRepository}.
 *
 * <p>Uses a {@link ConcurrentHashMap} for thread-safe, O(1) access.
 * Suitable for single-instance deployments and testing. For multi-instance
 * DataPlane deployments, replace with a distributed-cache-backed implementation
 * (Requirement 4.6).
 */
public class InMemoryRateLimitStateRepository implements RateLimitStateRepository {

    private final ConcurrentHashMap<String, BucketState> store = new ConcurrentHashMap<>();

    @Override
    public Optional<BucketState> get(String key) {
        return Optional.ofNullable(store.get(key));
    }

    @Override
    public void put(String key, BucketState state) {
        store.put(key, state);
    }

    @Override
    public void remove(String key) {
        store.remove(key);
    }
}
