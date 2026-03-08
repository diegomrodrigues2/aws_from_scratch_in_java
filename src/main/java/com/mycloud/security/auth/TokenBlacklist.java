package com.mycloud.security.auth;

import com.mycloud.security.repository.RevokedTokenRepository;

import java.util.Objects;

/**
 * Thread-safe blacklist of revoked JWT IDs (jti claims).
 * Delegates persistence to a {@link RevokedTokenRepository}, allowing the backing
 * store to be swapped (in-memory, database, etc.) without changing this class.
 *
 * <p>Requirement 3.9 — blacklist queryable in O(1) via hash structure.
 * Requirement 3.10 — revoked tokens are rejected on subsequent uses.
 */
public final class TokenBlacklist {

    private final RevokedTokenRepository repository;

    public TokenBlacklist(RevokedTokenRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    /**
     * Adds a token to the blacklist.
     *
     * @param jti    the JWT ID to revoke
     * @param expiry the token's expiry epoch-second (used for lazy cleanup)
     */
    public void revoke(String jti, long expiry) {
        repository.save(jti, expiry);
    }

    /**
     * Returns {@code true} if the given jti has been revoked.
     * Performs O(1) hash lookup.
     */
    public boolean isRevoked(String jti) {
        return repository.existsById(jti);
    }

    /**
     * Removes entries whose expiry is in the past.
     * Call periodically to prevent unbounded memory growth.
     */
    public void purgeExpired() {
        repository.deleteExpired();
    }
}
