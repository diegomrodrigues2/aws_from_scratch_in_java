package com.mycloud.compute.metadata;

/**
 * IMDSv2 session token granting access to instance metadata.
 */
public record IMDSToken(
        String tokenValue,
        String instanceId,
        long createdAt,
        long ttlSeconds,
        long expiresAt
) {
    /** Returns true if this token has passed its expiry time. */
    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }
}
