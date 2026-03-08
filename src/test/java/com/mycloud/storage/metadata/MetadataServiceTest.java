package com.mycloud.storage.metadata;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.model.BucketDirectoryEntry;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetadataServiceTest {

    @Test
    void looksUpPartitionsAndNotifiesObservers() {
        StorageServiceContext context = StorageTestSupport.createContext();
        BucketDirectoryEntry bucket = StorageTestSupport.createBucket(context, "meta-bucket");
        AtomicReference<PartitionMapChangeEvent> observed = new AtomicReference<>();
        context.metadataService().registerObserver(observed::set);

        PartitionInfo partition = context.metadataService().lookupPartition(bucket.bucketId(), "docs/readme.txt");
        context.metadataService().updateLeader(bucket.bucketId(), partition.shardId(), partition.replicas().get(1).replicaId());

        assertEquals(bucket.bucketId(), partition.bucketId());
        assertNotNull(observed.get());
        assertEquals(bucket.bucketId(), observed.get().bucketId());
        assertTrue(context.metadataService().getVersion(bucket.bucketId()) >= 2);
    }

    @Test
    void resolvesMultiplePartitionsAfterSplit() {
        StorageServiceContext context = StorageTestSupport.createContext();
        BucketDirectoryEntry bucket = StorageTestSupport.createBucket(context, "split-bucket");

        context.autoAdmin().splitPartition(bucket.bucketId(), bucket.bucketId() + "-shard-0", "m");
        var partitions = context.metadataService().resolvePartitionsForPrefix(bucket.bucketId(), "");

        assertEquals(2, partitions.size());
        assertEquals("", partitions.get(0).rangeStart());
        assertFalse(partitions.get(1).rangeStart().isBlank());
    }
}
