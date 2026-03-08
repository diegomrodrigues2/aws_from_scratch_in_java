package com.mycloud.dynamodb.admin;

/**
 * Split strategy that triggers when a partition exceeds configurable throughput thresholds.
 * Default thresholds are 3000 RCU/s and 1000 WCU/s.
 *
 * <p>Requisitos: 13.2, 13.3
 */
public class ThroughputBasedSplitStrategy implements SplitStrategy {

    private static final double DEFAULT_MAX_RCU_PER_SECOND = 3000.0;
    private static final double DEFAULT_MAX_WCU_PER_SECOND = 1000.0;

    private final double maxRCUPerSecond;
    private final double maxWCUPerSecond;

    public ThroughputBasedSplitStrategy() {
        this(DEFAULT_MAX_RCU_PER_SECOND, DEFAULT_MAX_WCU_PER_SECOND);
    }

    public ThroughputBasedSplitStrategy(double maxRCUPerSecond, double maxWCUPerSecond) {
        this.maxRCUPerSecond = maxRCUPerSecond;
        this.maxWCUPerSecond = maxWCUPerSecond;
    }

    @Override
    public boolean shouldSplit(PartitionMetrics metrics) {
        return metrics.getConsumedRCU() > maxRCUPerSecond
                || metrics.getConsumedWCU() > maxWCUPerSecond;
    }

    @Override
    public long chooseSplitPoint(PartitionMetrics metrics, KeyDistribution distribution) {
        return distribution.getMedianHash();
    }
}
