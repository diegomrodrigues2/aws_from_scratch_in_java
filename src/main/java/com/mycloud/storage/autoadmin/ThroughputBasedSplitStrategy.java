package com.mycloud.storage.autoadmin;

import java.util.List;
import java.util.Optional;

public final class ThroughputBasedSplitStrategy implements SplitStrategy {

    private final double readThreshold;
    private final double writeThreshold;

    public ThroughputBasedSplitStrategy() {
        this(5_500.0, 3_500.0);
    }

    public ThroughputBasedSplitStrategy(double readThreshold, double writeThreshold) {
        this.readThreshold = readThreshold;
        this.writeThreshold = writeThreshold;
    }

    @Override
    public Optional<String> chooseSplitPoint(PartitionMetrics metrics, KeyDistribution keyDistribution) {
        if (metrics.readRequestsPerSecond() < readThreshold && metrics.writeRequestsPerSecond() < writeThreshold) {
            return Optional.empty();
        }
        return hotMedian(keyDistribution.observedKeys());
    }

    private Optional<String> hotMedian(List<String> observedKeys) {
        if (observedKeys == null || observedKeys.size() < 2) {
            return Optional.empty();
        }
        List<String> sorted = observedKeys.stream().sorted().toList();
        return Optional.of(sorted.get(sorted.size() / 2));
    }
}
