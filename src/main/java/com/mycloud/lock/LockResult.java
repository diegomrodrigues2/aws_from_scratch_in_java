package com.mycloud.lock;

/**
 * Result of a lock acquisition attempt.
 *
 * <p>When {@code acquired} is {@code true}, {@code lease} contains the granted {@link Lease}.
 * When {@code acquired} is {@code false}, {@code lease} is {@code null} and {@code reason}
 * explains why the lock could not be granted.
 *
 * <p>Requirements: 6.1, 6.2
 */
public record LockResult(boolean acquired, Lease lease, String reason) {

    /** Convenience factory for a successful acquisition. */
    public static LockResult granted(Lease lease) {
        return new LockResult(true, lease, null);
    }

    /** Convenience factory for a rejected acquisition. */
    public static LockResult rejected(String reason) {
        return new LockResult(false, null, reason);
    }
}
