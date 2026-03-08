package com.mycloud.dynamodb.admin;

/**
 * Split strategy that triggers when a partition exceeds a configurable size threshold.
 * Default threshold is 10 GB.
 *
 * <p>Requisitos: 13.1, 13.3
 */
public class SizeBasedSplitStrategy implements SplitStrategy {

    private static final long DEFAULT_MAX_SIZE_BYTES = 10L * 1024 * 1024 * 1024; // 10 GB

    private final long maxSizeBytes;

    public SizeBasedSplitStrategy() {
        this(DEFAULT_MAX_SIZE_BYTES);
    }

    public SizeBasedSplitStrategy(long maxSizeBytes) {
        this.maxSizeBytes = maxSizeBytes;
    }

    @Override
    public boolean shouldSplit(PartitionMetrics metrics) {
        return metrics.getSizeBytes() > maxSizeBytes;
    }

    @Override
    public long chooseSplitPoint(PartitionMetrics metrics, KeyDistribution distribution) {
        return distribution.getMedianHash();
    }
}
