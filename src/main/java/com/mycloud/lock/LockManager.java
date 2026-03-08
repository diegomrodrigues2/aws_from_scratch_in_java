package com.mycloud.lock;

import com.mycloud.lock.repository.LockRepository;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Manages distributed locks using time-bounded {@link Lease}s and monotonically
 * increasing {@link FencingToken}s.
 *
 * <h2>Design decisions</h2>
 * <ul>
 *   <li>The {@link AtomicLong} fencing-token counter lives here (not in the repository)
 *       to guarantee a single, globally ordered sequence across all keys.</li>
 *   <li>Lease expiry is evaluated lazily on every {@code acquire} call — no background
 *       sweeper thread is required for correctness.</li>
 *   <li>All mutable lock state is delegated to the injected {@link LockRepository},
 *       keeping this class free of direct data-structure dependencies.</li>
 * </ul>
 *
 * <p>Requirements: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.8
 */
public final class LockManager {

    private final LockRepository lockRepository;
    private final AtomicLong fencingTokenCounter;

    /**
     * Creates a LockManager backed by the given repository.
     * The fencing-token counter starts at 0 and only ever increases.
     *
     * @param lockRepository storage for active leases; must not be null
     */
    public LockManager(LockRepository lockRepository) {
        this.lockRepository = Objects.requireNonNull(lockRepository, "lockRepository must not be null");
        this.fencingTokenCounter = new AtomicLong(0);
    }

    /**
     * Attempts to acquire an exclusive lock for {@code key} on behalf of {@code holderId}.
     *
     * <p>The lock is granted when:
     * <ul>
     *   <li>no lease exists for the key, or</li>
     *   <li>the existing lease has expired (lazy expiry — requirement 6.4 / 6.8).</li>
     * </ul>
     *
     * <p>When a lock is granted after an expired lease, the FencingToken is incremented
     * to prevent the previous holder from performing stale operations (requirement 6.8).
     *
     * @param key             the resource key to lock; must not be null
     * @param holderId        identifier of the requesting service; must not be null
     * @param leaseDurationMs how long the lease should be valid, in milliseconds
     * @return a {@link LockResult} indicating success or failure
     */
    public synchronized LockResult acquire(String key, String holderId, long leaseDurationMs) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(holderId, "holderId must not be null");

        Optional<Lease> existing = lockRepository.findByKey(key);

        if (existing.isPresent() && !existing.get().isExpired()) {
            Lease activeLease = existing.get();
            if (activeLease.getHolderId().equals(holderId)) {
                // Same holder re-acquiring — treat as success with the current lease
                return LockResult.granted(activeLease);
            }
            return LockResult.rejected(
                    "Lock for key '" + key + "' is held by '" + activeLease.getHolderId() + "'");
        }

        // Key is free (no lease or expired lease) — grant the lock
        FencingToken token = new FencingToken(fencingTokenCounter.incrementAndGet());
        long now = System.currentTimeMillis();
        Lease lease = new Lease(key, holderId, token, now + leaseDurationMs, now);
        lockRepository.save(lease);
        return LockResult.granted(lease);
    }

    /**
     * Renews the lease for {@code key} if the caller is the current holder and the
     * lease has not yet expired.
     *
     * @param key         the locked key; must not be null
     * @param holderId    must match the current lease holder; must not be null
     * @param extensionMs additional milliseconds to add to the current expiry
     * @return {@code true} if the lease was successfully renewed, {@code false} otherwise
     */
    public synchronized boolean renew(String key, String holderId, long extensionMs) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(holderId, "holderId must not be null");

        Optional<Lease> existing = lockRepository.findByKey(key);
        if (existing.isEmpty()) {
            return false;
        }

        Lease lease = existing.get();
        if (!lease.getHolderId().equals(holderId) || lease.isExpired()) {
            return false;
        }

        Lease renewed = lease.withExtendedExpiry(lease.getExpiresAt() + extensionMs);
        lockRepository.save(renewed);
        return true;
    }

    /**
     * Releases the lock for {@code key} if the caller is the current holder.
     *
     * @param key      the locked key; must not be null
     * @param holderId must match the current lease holder; must not be null
     * @return {@code true} if the lock was released, {@code false} if the caller is not the holder
     */
    public synchronized boolean release(String key, String holderId) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(holderId, "holderId must not be null");

        Optional<Lease> existing = lockRepository.findByKey(key);
        if (existing.isEmpty()) {
            return false;
        }

        Lease lease = existing.get();
        if (!lease.getHolderId().equals(holderId)) {
            return false;
        }

        lockRepository.delete(key);
        return true;
    }

    /**
     * Validates that the presented {@link FencingToken} is current for the given key.
     *
     * <p>A token is valid when its value is greater than or equal to the token stored in
     * the active lease for that key. This rejects operations from stale lock holders
     * whose leases have since been superseded (requirement 6.6).
     *
     * @param key   the resource key; must not be null
     * @param token the token to validate; must not be null
     * @return {@code true} if the token is valid (not obsolete), {@code false} otherwise
     */
    public synchronized boolean validateFencingToken(String key, FencingToken token) {
        Objects.requireNonNull(key, "key must not be null");
        Objects.requireNonNull(token, "token must not be null");

        Optional<Lease> existing = lockRepository.findByKey(key);
        if (existing.isEmpty()) {
            // No active lease — nothing to validate against; reject to be safe
            return false;
        }

        Lease lease = existing.get();
        // Token is valid if it is >= the token in the current (possibly expired) lease
        return token.compareTo(lease.getFencingToken()) >= 0;
    }
}
