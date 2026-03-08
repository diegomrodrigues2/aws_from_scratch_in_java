package com.mycloud.lock;

import java.util.Objects;

/**
 * Represents a time-bounded exclusive lock grant for a specific key.
 *
 * <p>A Lease is immutable. To extend its duration the LockManager creates a new Lease
 * with an updated {@code expiresAt}, keeping the same {@link FencingToken}.
 *
 * <p>Requirements: 6.1, 6.3, 6.4
 */
public final class Lease {

    private final String lockKey;
    private final String holderId;
    private final FencingToken fencingToken;
    private final long expiresAt;   // epoch millis
    private final long createdAt;   // epoch millis

    public Lease(String lockKey, String holderId, FencingToken fencingToken,
                 long expiresAt, long createdAt) {
        this.lockKey = Objects.requireNonNull(lockKey, "lockKey must not be null");
        this.holderId = Objects.requireNonNull(holderId, "holderId must not be null");
        this.fencingToken = Objects.requireNonNull(fencingToken, "fencingToken must not be null");
        this.expiresAt = expiresAt;
        this.createdAt = createdAt;
    }

    public String getLockKey() {
        return lockKey;
    }

    public String getHolderId() {
        return holderId;
    }

    public FencingToken getFencingToken() {
        return fencingToken;
    }

    public long getExpiresAt() {
        return expiresAt;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    /** Returns {@code true} if the lease has passed its expiration time. */
    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }

    /**
     * Creates a renewed copy of this lease with a new expiration time.
     * The FencingToken is preserved — only the holder may renew.
     */
    public Lease withExtendedExpiry(long newExpiresAt) {
        return new Lease(lockKey, holderId, fencingToken, newExpiresAt, createdAt);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof Lease)) return false;
        Lease other = (Lease) obj;
        return expiresAt == other.expiresAt
                && createdAt == other.createdAt
                && lockKey.equals(other.lockKey)
                && holderId.equals(other.holderId)
                && fencingToken.equals(other.fencingToken);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lockKey, holderId, fencingToken, expiresAt, createdAt);
    }

    @Override
    public String toString() {
        return "Lease{lockKey='" + lockKey + "', holderId='" + holderId
                + "', fencingToken=" + fencingToken
                + ", expiresAt=" + expiresAt + ", createdAt=" + createdAt + "}";
    }
}
