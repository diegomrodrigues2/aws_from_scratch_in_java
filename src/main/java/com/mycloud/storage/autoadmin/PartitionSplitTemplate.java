package com.mycloud.storage.autoadmin;

import com.mycloud.storage.metadata.PartitionInfo;
import com.mycloud.storage.model.MetadataPartition;

import java.util.List;
import java.util.Objects;

/**
 * Template method that keeps split sequencing deterministic while allowing concrete hooks.
 */
public abstract class PartitionSplitTemplate {

    public final SplitResult splitPartition(PartitionInfo partition, String splitPoint) {
        Objects.requireNonNull(partition, "partition must not be null");
        Objects.requireNonNull(splitPoint, "splitPoint must not be null");
        List<MetadataPartition> children = List.of();
        try {
            children = createChildPartitions(partition, splitPoint);
            copySnapshot(partition, children);
            tailWal(partition, children);
            atomicCutover(partition, children);
            cleanup(partition, children);
            return new SplitResult(partition.bucketId(), partition.shardId(), splitPoint, children, false);
        } catch (RuntimeException ex) {
            rollback(partition, children);
            return new SplitResult(partition.bucketId(), partition.shardId(), splitPoint, children, true);
        }
    }

    protected abstract List<MetadataPartition> createChildPartitions(PartitionInfo partition, String splitPoint);

    protected abstract void copySnapshot(PartitionInfo partition, List<MetadataPartition> children);

    protected abstract void tailWal(PartitionInfo partition, List<MetadataPartition> children);

    protected abstract void atomicCutover(PartitionInfo partition, List<MetadataPartition> children);

    protected abstract void cleanup(PartitionInfo partition, List<MetadataPartition> children);

    protected void rollback(PartitionInfo partition, List<MetadataPartition> children) {
        // The default rollback is a no-op; concrete implementations only need to
        // override it when cutover has already mutated shared state.
    }
}
