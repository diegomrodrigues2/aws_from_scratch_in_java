package com.mycloud.storage.autoadmin;

import java.util.List;
import java.util.Optional;

public final class SizeBasedSplitStrategy implements SplitStrategy {

    private final long metadataThresholdBytes;

    public SizeBasedSplitStrategy() {
        this(10L * 1024 * 1024 * 1024);
    }

    public SizeBasedSplitStrategy(long metadataThresholdBytes) {
        this.metadataThresholdBytes = metadataThresholdBytes;
    }

    @Override
    public Optional<String> chooseSplitPoint(PartitionMetrics metrics, KeyDistribution keyDistribution) {
        if (metrics.metadataSizeBytes() < metadataThresholdBytes) {
            return Optional.empty();
        }
        return medianKey(keyDistribution.observedKeys());
    }

    private Optional<String> medianKey(List<String> observedKeys) {
        if (observedKeys == null || observedKeys.size() < 2) {
            return Optional.empty();
        }
        List<String> sorted = observedKeys.stream().sorted().toList();
        return Optional.of(sorted.get(sorted.size() / 2));
    }
}
