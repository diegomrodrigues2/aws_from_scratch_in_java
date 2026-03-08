package com.mycloud.storage.async.scrubber;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.dataplane.FailureMode;
import com.mycloud.storage.dataplane.MockStorageNodeAdapter;
import com.mycloud.storage.model.enums.StorageClass;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScrubberTest {

    @Test
    void repairsCorruptedPayloadsDuringScan() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "scrubber-bucket");
        var partitionContext = StorageTestSupport.partitionContext(context, "scrubber-bucket", "docs/file.txt");

        context.storageApi().putObject(new PutObjectRequest(
                "scrubber-bucket", "docs/file.txt", "payload".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));
        MockStorageNodeAdapter adapter = (MockStorageNodeAdapter) context.storageNodeManager().getAdapter(partitionContext.leaderNodeId());
        String manifestId = context.objectVersionRepository().findByBucketAndKey(partitionContext.bucketId(), "docs/file.txt").get(0).manifestId();
        adapter.corruptPayload(manifestId);

        Scrubber scrubber = new Scrubber(context.storageNodeManager(), null, 1);
        scrubber.runFullScan();

        assertTrue(adapter.verifyIntegrity(manifestId));
        assertTrue(scrubber.degradedPayloads().isEmpty());
    }

    @Test
    void emitsAlertWhenRepairIsImpossible() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "scrubber-failure");
        var partitionContext = StorageTestSupport.partitionContext(context, "scrubber-failure", "docs/bad.txt");
        MockStorageNodeAdapter adapter = (MockStorageNodeAdapter) context.storageNodeManager().ensureAdapter(
                partitionContext.leaderNodeId(),
                partitionContext.leaderAvailabilityZone()
        );
        adapter.setFailureMode(FailureMode.CORRUPTION);
        context.storageApi().putObject(new PutObjectRequest(
                "scrubber-failure", "docs/bad.txt", "payload".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));
        adapter.setFailureMode(FailureMode.NONE);

        Scrubber scrubber = new Scrubber(context.storageNodeManager(), null, 1);
        scrubber.runFullScan();

        assertFalse(scrubber.alerts().isEmpty());
        assertFalse(scrubber.degradedPayloads().isEmpty());
    }
}
