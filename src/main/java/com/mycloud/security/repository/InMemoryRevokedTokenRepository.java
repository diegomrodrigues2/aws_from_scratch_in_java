package com.mycloud.security.repository;

import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of {@link RevokedTokenRepository}.
 * Thread-safe via {@link ConcurrentHashMap} for O(1) lookup.
 *
 * <p>Requirement 3.9 — blacklist queryable in O(1) via hash structure.
 * Requirement 3.10 — revoked tokens are rejected on subsequent uses.
 */
public final class InMemoryRevokedTokenRepository implements RevokedTokenRepository {

    /** jti → expiry epoch-second */
    private final ConcurrentHashMap<String, Long> revoked = new ConcurrentHashMap<>();

    @Override
    public void save(String jti, long expiryEpochSecond) {
        revoked.put(jti, expiryEpochSecond);
    }

    @Override
    public boolean existsById(String jti) {
        return revoked.containsKey(jti);
    }

    @Override
    public void deleteExpired() {
        long now = System.currentTimeMillis() / 1000L;
        revoked.entrySet().removeIf(e -> e.getValue() < now);
    }
}
