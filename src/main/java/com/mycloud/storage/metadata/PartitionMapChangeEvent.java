package com.mycloud.storage.metadata;

import java.util.Objects;

public record PartitionMapChangeEvent(
        String bucketId,
        String shardId,
        String updateType,
        long version
) {
    public PartitionMapChangeEvent {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(shardId, "shardId must not be null");
        Objects.requireNonNull(updateType, "updateType must not be null");
    }
}
