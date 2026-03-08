package com.mycloud.dynamodb.admin;

/**
 * Strategy pattern (GoF) for partition split decisions.
 * Implementations encapsulate the algorithm for deciding when and where to split a partition.
 *
 * <p>Requisitos: 13.1, 13.2, 13.3, 16.2
 */
public interface SplitStrategy {

    /**
     * Returns the hash value at which to split the partition.
     * The split point is based on observed key distribution, not necessarily the midpoint.
     *
     * @param metrics      runtime metrics of the partition (size, throughput, item count)
     * @param distribution observed key distribution within the partition
     * @return hash value that becomes the boundary between the two child partitions
     */
    long chooseSplitPoint(PartitionMetrics metrics, KeyDistribution distribution);

    /**
     * Returns true if the partition should be split according to this strategy's criteria.
     *
     * @param metrics runtime metrics of the partition
     * @return true if a split should be triggered
     */
    boolean shouldSplit(PartitionMetrics metrics);
}
