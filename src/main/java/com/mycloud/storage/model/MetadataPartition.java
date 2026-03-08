package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.SplitState;

import java.util.Objects;

public record MetadataPartition(
        String bucketId,
        String rangeStart,
        String rangeEnd,
        String shardId,
        long epoch,
        SplitState splitState,
        ReplicationGroup replicationGroup
) {
    public MetadataPartition {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        rangeStart = rangeStart == null ? "" : rangeStart;
        rangeEnd = rangeEnd == null ? Character.toString(Character.MAX_VALUE) : rangeEnd;
        Objects.requireNonNull(shardId, "shardId must not be null");
        splitState = splitState == null ? SplitState.NONE : splitState;
        Objects.requireNonNull(replicationGroup, "replicationGroup must not be null");
    }

    public boolean covers(String key) {
        String candidate = key == null ? "" : key;
        return candidate.compareTo(rangeStart) >= 0 && candidate.compareTo(rangeEnd) <= 0;
    }
}
