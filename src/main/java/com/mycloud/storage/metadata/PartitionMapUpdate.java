package com.mycloud.storage.metadata;

import com.mycloud.storage.model.MetadataPartition;

import java.util.Objects;

public record PartitionMapUpdate(
        String shardId,
        String rangeStart,
        MetadataPartition partition,
        UpdateType updateType
) {
    public PartitionMapUpdate {
        Objects.requireNonNull(shardId, "shardId must not be null");
        rangeStart = rangeStart == null ? "" : rangeStart;
        Objects.requireNonNull(updateType, "updateType must not be null");
        if (updateType != UpdateType.REMOVE) {
            Objects.requireNonNull(partition, "partition must not be null");
        }
    }

    public enum UpdateType {
        ADD,
        UPDATE,
        REMOVE
    }
}
