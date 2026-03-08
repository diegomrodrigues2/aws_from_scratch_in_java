package com.mycloud.dynamodb.admin;

/**
 * Value object describing the key distribution within a partition.
 * The medianHash represents the observed median key hash, used as the split point
 * to produce balanced child partitions based on actual data distribution.
 */
public class KeyDistribution {

    private final String partitionId;
    private final long keyRangeStart;
    private final long keyRangeEnd;
    private final long medianHash;

    public KeyDistribution(String partitionId, long keyRangeStart, long keyRangeEnd, long medianHash) {
        this.partitionId = partitionId;
        this.keyRangeStart = keyRangeStart;
        this.keyRangeEnd = keyRangeEnd;
        this.medianHash = medianHash;
    }

    /**
     * Creates a KeyDistribution assuming uniform key distribution.
     * Sets medianHash to the midpoint of the key range.
     */
    public static KeyDistribution uniform(long start, long end) {
        long median = start + (end - start) / 2;
        return new KeyDistribution(null, start, end, median);
    }

    public String getPartitionId() {
        return partitionId;
    }

    public long getKeyRangeStart() {
        return keyRangeStart;
    }

    public long getKeyRangeEnd() {
        return keyRangeEnd;
    }

    public long getMedianHash() {
        return medianHash;
    }
}
