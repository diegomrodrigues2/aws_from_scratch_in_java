package com.mycloud.dynamodb.model;

import java.util.Objects;

public class Partition {

    private final String partitionId;
    private final String tableId;
    private final KeyRange keyRange;
    private final String replicationGroupId;
    private final PartitionStatus status;
    private final long sizeBytes;
    private final long consumedRCU;
    private final long consumedWCU;

    public Partition(String partitionId, String tableId, KeyRange keyRange,
                     String replicationGroupId, PartitionStatus status,
                     long sizeBytes, long consumedRCU, long consumedWCU) {
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.keyRange = Objects.requireNonNull(keyRange, "keyRange must not be null");
        this.replicationGroupId = Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.sizeBytes = sizeBytes;
        this.consumedRCU = consumedRCU;
        this.consumedWCU = consumedWCU;
    }

    public String getPartitionId() { return partitionId; }
    public String getTableId() { return tableId; }
    public KeyRange getKeyRange() { return keyRange; }
    public String getReplicationGroupId() { return replicationGroupId; }
    public PartitionStatus getStatus() { return status; }
    public long getSizeBytes() { return sizeBytes; }
    public long getConsumedRCU() { return consumedRCU; }
    public long getConsumedWCU() { return consumedWCU; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Partition)) return false;
        Partition that = (Partition) o;
        return sizeBytes == that.sizeBytes && consumedRCU == that.consumedRCU
                && consumedWCU == that.consumedWCU
                && Objects.equals(partitionId, that.partitionId)
                && Objects.equals(tableId, that.tableId)
                && Objects.equals(keyRange, that.keyRange)
                && Objects.equals(replicationGroupId, that.replicationGroupId)
                && status == that.status;
    }

    @Override
    public int hashCode() {
        return Objects.hash(partitionId, tableId, keyRange, replicationGroupId,
                status, sizeBytes, consumedRCU, consumedWCU);
    }
}
