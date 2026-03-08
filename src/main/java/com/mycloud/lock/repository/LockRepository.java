package com.mycloud.lock.repository;

import com.mycloud.lock.Lease;

import java.util.Optional;

/**
 * Persistence contract for active {@link Lease} entries.
 *
 * <p>Implementations are responsible for thread-safe storage and retrieval.
 * The LockManager delegates all state management to this repository, keeping
 * itself free of direct data-structure dependencies.
 *
 * <p>Requirements: 6.1, 6.2, 6.3, 6.4, 6.7
 */
public interface LockRepository {

    /**
     * Persists or replaces the lease for the given lock key.
     *
     * @param lease the lease to store; must not be null
     */
    void save(Lease lease);

    /**
     * Returns the current lease for the given key, or empty if no lease exists.
     *
     * @param lockKey the key to look up; must not be null
     */
    Optional<Lease> findByKey(String lockKey);

    /**
     * Removes the lease associated with the given key, if present.
     *
     * @param lockKey the key whose lease should be removed; must not be null
     */
    void delete(String lockKey);
}
