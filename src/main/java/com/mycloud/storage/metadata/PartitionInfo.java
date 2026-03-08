package com.mycloud.storage.metadata;

import com.mycloud.storage.model.MetadataPartition;
import com.mycloud.storage.model.ReplicationGroup;
import com.mycloud.storage.model.Replica;
import com.mycloud.storage.model.enums.SplitState;

import java.util.List;
import java.util.Objects;

public record PartitionInfo(
        String bucketId,
        String shardId,
        String rangeStart,
        String rangeEnd,
        ReplicationGroup replicationGroup,
        long epoch,
        SplitState splitState
) {
    public PartitionInfo {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(shardId, "shardId must not be null");
        rangeStart = rangeStart == null ? "" : rangeStart;
        rangeEnd = rangeEnd == null ? Character.toString(Character.MAX_VALUE) : rangeEnd;
        Objects.requireNonNull(replicationGroup, "replicationGroup must not be null");
        splitState = splitState == null ? SplitState.NONE : splitState;
    }

    public static PartitionInfo fromPartition(MetadataPartition partition) {
        return new PartitionInfo(
                partition.bucketId(),
                partition.shardId(),
                partition.rangeStart(),
                partition.rangeEnd(),
                partition.replicationGroup(),
                partition.epoch(),
                partition.splitState()
        );
    }

    public MetadataPartition toPartition() {
        return new MetadataPartition(
                bucketId,
                rangeStart,
                rangeEnd,
                shardId,
                epoch,
                splitState,
                replicationGroup
        );
    }

    public boolean covers(String objectKey) {
        String candidate = objectKey == null ? "" : objectKey;
        return candidate.compareTo(rangeStart) >= 0 && candidate.compareTo(rangeEnd) <= 0;
    }

    public String leaderId() {
        return replicationGroup.leaderId();
    }

    public List<Replica> replicas() {
        return replicationGroup.replicas();
    }
}
