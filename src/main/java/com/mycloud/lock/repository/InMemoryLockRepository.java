package com.mycloud.lock.repository;

import com.mycloud.lock.Lease;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, in-memory implementation of {@link LockRepository}.
 *
 * <p>Suitable for single-node deployments and testing. A distributed deployment
 * would replace this with a Redis- or database-backed implementation.
 *
 * <p>Requirements: 6.1, 6.2, 6.3, 6.4, 6.7
 */
public final class InMemoryLockRepository implements LockRepository {

    private final ConcurrentHashMap<String, Lease> store = new ConcurrentHashMap<>();

    @Override
    public void save(Lease lease) {
        store.put(lease.getLockKey(), lease);
    }

    @Override
    public Optional<Lease> findByKey(String lockKey) {
        return Optional.ofNullable(store.get(lockKey));
    }

    @Override
    public void delete(String lockKey) {
        store.remove(lockKey);
    }
}
