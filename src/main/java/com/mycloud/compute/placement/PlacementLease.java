package com.mycloud.compute.placement;

/**
 * Transactional capacity reservation on a host, with an expiry deadline.
 * Must be confirmed before {@code expiresAt} or the capacity is released.
 */
public record PlacementLease(
        String leaseId,
        String hostId,
        String instanceId,
        int reservedVCPUs,
        long reservedMemoryMB,
        long expiresAt,
        long createdAt,
        String lockKey
) {
    /** Returns true if this lease has passed its expiry time. */
    public boolean isExpired() {
        return System.currentTimeMillis() > expiresAt;
    }
}
