package com.mycloud.storage.autoadmin;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.metadata.PartitionInfo;
import com.mycloud.storage.model.MetadataPartition;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AutoAdminTest {

    @Test
    void splitsPartitionsByObservedPressureAndRespectsCooldown() {
        StorageServiceContext context = StorageTestSupport.createContext();
        var bucket = StorageTestSupport.createBucket(context, "autoadmin-bucket");
        String shardId = bucket.bucketId() + "-shard-0";

        context.autoAdmin().recordPartitionMetrics(new PartitionMetrics(bucket.bucketId(), shardId, 20L * 1024 * 1024 * 1024, 6_000.0, 4_000.0, System.currentTimeMillis()));
        context.autoAdmin().recordKeyDistribution(new KeyDistribution(bucket.bucketId(), shardId, List.of("a", "f", "m", "t", "z")));
        context.autoAdmin().monitorPartitions(bucket.bucketId());
        int partitionsAfterFirstSplit = context.metadataService().listPartitions(bucket.bucketId()).size();

        context.autoAdmin().monitorPartitions(bucket.bucketId());

        assertEquals(2, partitionsAfterFirstSplit);
        assertEquals(2, context.metadataService().listPartitions(bucket.bucketId()).size());
        assertTrue(context.autoAdmin().events().stream().anyMatch(event -> event.startsWith("SPLIT")));
    }

    @Test
    void rollsBackFailedSplits() {
        StorageServiceContext context = StorageTestSupport.createContext();
        var bucket = StorageTestSupport.createBucket(context, "autoadmin-rollback");
        AtomicBoolean rolledBack = new AtomicBoolean(false);
        PartitionSplitTemplate failingTemplate = new PartitionSplitTemplate() {
            @Override
            protected List<MetadataPartition> createChildPartitions(PartitionInfo partition, String splitPoint) {
                return List.of(partition.toPartition());
            }

            @Override
            protected void copySnapshot(PartitionInfo partition, List<MetadataPartition> children) {}

            @Override
            protected void tailWal(PartitionInfo partition, List<MetadataPartition> children) {}

            @Override
            protected void atomicCutover(PartitionInfo partition, List<MetadataPartition> children) {
                throw new IllegalStateException("boom");
            }

            @Override
            protected void cleanup(PartitionInfo partition, List<MetadataPartition> children) {}

            @Override
            protected void rollback(PartitionInfo partition, List<MetadataPartition> children) {
                rolledBack.set(true);
            }
        };
        AutoAdmin admin = new AutoAdmin(
                context.metadataService(),
                context.storageNodeManager(),
                List.of((metrics, distribution) -> Optional.of("m")),
                null,
                0L,
                failingTemplate
        );

        SplitResult result = admin.splitPartition(bucket.bucketId(), bucket.bucketId() + "-shard-0", "m");

        assertTrue(result.rolledBack());
        assertTrue(rolledBack.get());
    }
}
