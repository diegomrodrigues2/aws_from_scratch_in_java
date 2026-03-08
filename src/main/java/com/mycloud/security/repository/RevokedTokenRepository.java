package com.mycloud.security.repository;

/**
 * Persistence contract for revoked JWT IDs (jti claims).
 * Implementations may be backed by an in-memory store or a database.
 *
 * <p>Requirement 3.9 — blacklist queryable in O(1) via hash structure.
 * Requirement 3.10 — revoked tokens are rejected on subsequent uses.
 */
public interface RevokedTokenRepository {

    /** Marks the given jti as revoked, storing its expiry epoch-second for cleanup. */
    void save(String jti, long expiryEpochSecond);

    /** Returns {@code true} if the given jti has been revoked. */
    boolean existsById(String jti);

    /** Removes all entries whose expiry is in the past. */
    void deleteExpired();
}
