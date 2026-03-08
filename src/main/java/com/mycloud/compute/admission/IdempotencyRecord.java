package com.mycloud.compute.admission;

/**
 * Record tracking a previously processed client token to ensure idempotency.
 * Indexed by (accountId, region, clientToken) with O(1) lookup.
 */
public record IdempotencyRecord(
        String accountId,
        String region,
        String clientToken,
        String payloadHash,
        String resultJson,
        long createdAt,
        long expiresAt
) {
    /** Returns true if this record has passed its expiry time. */
    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }
}
