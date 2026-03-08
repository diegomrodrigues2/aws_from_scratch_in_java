package com.mycloud.dynamodb.admin;

/**
 * Value object holding runtime metrics for a partition.
 * Used by SplitStrategy implementations to decide whether and where to split.
 */
public class PartitionMetrics {

    private final String partitionId;
    private final long sizeBytes;
    private final double consumedRCU;
    private final double consumedWCU;
    private final long itemCount;

    public PartitionMetrics(String partitionId, long sizeBytes, double consumedRCU,
                            double consumedWCU, long itemCount) {
        this.partitionId = partitionId;
        this.sizeBytes = sizeBytes;
        this.consumedRCU = consumedRCU;
        this.consumedWCU = consumedWCU;
        this.itemCount = itemCount;
    }

    public String getPartitionId() {
        return partitionId;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public double getConsumedRCU() {
        return consumedRCU;
    }

    public double getConsumedWCU() {
        return consumedWCU;
    }

    public long getItemCount() {
        return itemCount;
    }
}
