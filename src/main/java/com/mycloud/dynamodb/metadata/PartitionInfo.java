package com.mycloud.dynamodb.metadata;

import com.mycloud.dynamodb.model.KeyRange;
import com.mycloud.dynamodb.model.PartitionStatus;
import com.mycloud.dynamodb.model.Replica;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable value object holding all metadata for a single partition.
 * Stored in the MetadataService PartitionMap indexed by key-range boundary.
 *
 * Requirements: 3.1, 3.2
 */
public class PartitionInfo {

    private final String partitionId;
    private final String tableId;
    private final KeyRange keyRange;
    private final String replicationGroupId;
    private final String leaderId;
    private final List<Replica> replicas;
    private final PartitionStatus partitionStatus;
    private final long mapVersion;

    public PartitionInfo(String partitionId, String tableId, KeyRange keyRange,
                         String replicationGroupId, String leaderId, List<Replica> replicas,
                         PartitionStatus partitionStatus, long mapVersion) {
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.keyRange = Objects.requireNonNull(keyRange, "keyRange must not be null");
        this.replicationGroupId = Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");
        this.leaderId = leaderId;
        this.replicas = Collections.unmodifiableList(
                Objects.requireNonNull(replicas, "replicas must not be null"));
        this.partitionStatus = Objects.requireNonNull(partitionStatus, "partitionStatus must not be null");
        this.mapVersion = mapVersion;
    }

    public String getPartitionId() { return partitionId; }
    public String getTableId() { return tableId; }
    public KeyRange getKeyRange() { return keyRange; }
    public String getReplicationGroupId() { return replicationGroupId; }
    /** May be null when no leader has been elected yet. */
    public String getLeaderId() { return leaderId; }
    public List<Replica> getReplicas() { return replicas; }
    public PartitionStatus getPartitionStatus() { return partitionStatus; }
    public long getMapVersion() { return mapVersion; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof PartitionInfo)) return false;
        PartitionInfo that = (PartitionInfo) o;
        return mapVersion == that.mapVersion
                && Objects.equals(partitionId, that.partitionId)
                && Objects.equals(tableId, that.tableId)
                && Objects.equals(keyRange, that.keyRange)
                && Objects.equals(replicationGroupId, that.replicationGroupId)
                && Objects.equals(leaderId, that.leaderId)
                && Objects.equals(replicas, that.replicas)
                && partitionStatus == that.partitionStatus;
    }

    @Override
    public int hashCode() {
        return Objects.hash(partitionId, tableId, keyRange, replicationGroupId,
                leaderId, replicas, partitionStatus, mapVersion);
    }
}
