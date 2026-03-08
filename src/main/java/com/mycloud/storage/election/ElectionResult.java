package com.mycloud.storage.election;

public record ElectionResult(
        boolean elected,
        String replicationGroupId,
        String leaderId,
        long leaseExpiresAt,
        String reason
) {
    public static ElectionResult success(String replicationGroupId, String leaderId, long leaseExpiresAt) {
        return new ElectionResult(true, replicationGroupId, leaderId, leaseExpiresAt, null);
    }

    public static ElectionResult failure(String replicationGroupId, String reason) {
        return new ElectionResult(false, replicationGroupId, null, 0L, reason);
    }
}
