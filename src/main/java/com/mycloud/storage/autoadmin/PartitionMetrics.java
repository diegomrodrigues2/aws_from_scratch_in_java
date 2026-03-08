package com.mycloud.storage.autoadmin;

import java.util.Objects;

public record PartitionMetrics(
        String bucketId,
        String shardId,
        long metadataSizeBytes,
        double readRequestsPerSecond,
        double writeRequestsPerSecond,
        long sampledAt
) {
    public PartitionMetrics {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(shardId, "shardId must not be null");
    }
}
