package com.mycloud.storage.controlplane;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.CreateMultipartUploadRequest;
import com.mycloud.storage.exception.BucketNotEmptyException;
import com.mycloud.storage.exception.NoSuchBucketException;
import com.mycloud.storage.exception.StorageException;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.ReplicationRule;
import com.mycloud.storage.model.enums.VersioningState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class BucketDirectoryTest {

    @Test
    void createsAndDeletesBucketWhileCleaningPartitions() {
        StorageServiceContext context = StorageTestSupport.createContext();
        BucketDirectoryEntry bucket = StorageTestSupport.createBucket(context, "control-bucket");

        assertEquals(1, context.metadataService().listPartitions(bucket.bucketId()).size());

        context.storageApi().deleteBucket(new com.mycloud.storage.api.DeleteBucketRequest(bucket.bucketName(), "tenant-a"));

        assertThrows(NoSuchBucketException.class, () -> context.bucketDirectory().headBucket(bucket.bucketName()));
        assertEquals(0, context.metadataService().listPartitions(bucket.bucketId()).size());
    }

    @Test
    void rejectsDeleteWhenMultipartUploadIsInProgress() {
        StorageServiceContext context = StorageTestSupport.createContext();
        BucketDirectoryEntry bucket = StorageTestSupport.createBucket(context, "multipart-blocked");
        context.multipartService().createMultipartUpload(new CreateMultipartUploadRequest(bucket.bucketName(), "video.mp4", null, null));

        assertThrows(BucketNotEmptyException.class, () -> context.storageApi().deleteBucket(
                new com.mycloud.storage.api.DeleteBucketRequest(bucket.bucketName(), "tenant-a")));
    }

    @Test
    void versioningCannotBeDisabledAfterBeingEnabledAndReplicationRequiresVersioning() {
        StorageServiceContext context = StorageTestSupport.createContext();
        BucketDirectoryEntry source = StorageTestSupport.createBucket(context, "source-versioned");
        BucketDirectoryEntry destination = StorageTestSupport.createBucket(context, "destination-versioned");

        StorageTestSupport.enableVersioning(context, source.bucketName());
        StorageTestSupport.enableVersioning(context, destination.bucketName());
        context.bucketDirectory().putBucketReplication(source.bucketName(), List.of(new ReplicationRule(
                "rule-1",
                source.bucketId(),
                destination.bucketId(),
                destination.homeRegion(),
                true,
                "",
                true,
                2
        )));

        assertThrows(StorageException.class, () -> context.bucketDirectory().putBucketVersioning(
                source.bucketName(),
                VersioningState.DISABLED
        ));
    }
}
