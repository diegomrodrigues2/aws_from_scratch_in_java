package com.mycloud.storage.async.gc;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.AbortMultipartUploadRequest;
import com.mycloud.storage.api.CreateMultipartUploadRequest;
import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.api.UploadPartRequest;
import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.enums.MultipartUploadState;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.model.enums.OperationType;
import com.mycloud.storage.model.enums.StorageClass;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GarbageCollectorTest {

    @Test
    void collectsGcEligibleVersionsAndAbortedMultipartParts() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "gc-bucket");
        GarbageCollector collector = new GarbageCollector(
                context.metadataService(),
                context.objectVersionRepository(),
                context.multipartUploadRepository(),
                context.multipartPartRepository(),
                context.storageNodeManager(),
                null,
                0L,
                0L
        );

        context.storageApi().putObject(new PutObjectRequest(
                "gc-bucket", "logs/app.log", "payload".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));
        ObjectVersion version = context.objectVersionRepository().findByBucketAndKey(
                context.bucketDirectory().requireActiveBucket("gc-bucket").bucketId(),
                "logs/app.log"
        ).get(0);
        collector.onEntries(List.of(new ChangeLogEntry(
                "entry-1", version.bucketId(), version.objectKey(), version.versionId(),
                OperationType.DELETE, version.manifestId(), null, System.currentTimeMillis(),
                context.metadataService().lookupPartition(version.bucketId(), version.objectKey()).shardId(), 1L
        )));
        context.storageApi().deleteObject(new DeleteObjectRequest("gc-bucket", "logs/app.log", null));
        collector.collectEligibleVersions();

        assertTrue(context.objectVersionRepository().findByBucketAndKey(version.bucketId(), "logs/app.log").isEmpty());

        var upload = context.multipartService().createMultipartUpload(new CreateMultipartUploadRequest("gc-bucket", "large.bin", null, null));
        context.multipartService().uploadPart(new UploadPartRequest("gc-bucket", "large.bin", upload.uploadId(), 1, "tmp".getBytes(StandardCharsets.UTF_8), null, null));
        context.multipartService().abortMultipartUpload(new AbortMultipartUploadRequest("gc-bucket", "large.bin", upload.uploadId()));
        MultipartUpload aborted = context.multipartUploadRepository().findById(upload.uploadId()).orElseThrow();
        context.multipartUploadRepository().save(new MultipartUpload(
                aborted.uploadId(), aborted.bucketId(), aborted.objectKey(), aborted.tentativeVersionId(), aborted.checksumAlg(),
                aborted.metadataBlob(), 0L, MultipartUploadState.ABORTED
        ));
        collector.collectOrphanedMultipartParts();

        assertFalse(context.multipartUploadRepository().findById(upload.uploadId()).isPresent());
        assertEquals(0, context.multipartPartRepository().findByUpload(upload.uploadId()).size());
    }

    @Test
    void doesNotDeleteManifestsStillReferencedByCommittedVersions() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "gc-ref-bucket");

        context.storageApi().putObject(new PutObjectRequest(
                "gc-ref-bucket", "shared.txt", "payload".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));
        ObjectVersion committed = context.objectVersionRepository().findByBucketAndKey(
                context.bucketDirectory().requireActiveBucket("gc-ref-bucket").bucketId(),
                "shared.txt"
        ).get(0);
        context.objectVersionRepository().save(new ObjectVersion(
                committed.bucketId(), committed.objectKey(), committed.versionId() + "-gc", ObjectVersionState.GC_ELIGIBLE,
                committed.manifestId(), committed.deleteMarker(), committed.metadataBlob(), committed.tagsBlob(), committed.aclBlobOrRef(),
                committed.createdHlc(), committed.sourceRegion(), committed.replicationStatus(), committed.etag(), committed.checksumAlgorithm(),
                committed.checksumValue(), committed.sizeBytes(), committed.storageClass(), committed.sourceVersionId()
        ));

        GarbageCollector collector = new GarbageCollector(
                context.metadataService(),
                context.objectVersionRepository(),
                context.multipartUploadRepository(),
                context.multipartPartRepository(),
                context.storageNodeManager(),
                null,
                0L,
                0L
        );
        collector.onEntries(List.of(new ChangeLogEntry(
                "entry-2", committed.bucketId(), committed.objectKey(), committed.versionId(),
                OperationType.DELETE, committed.manifestId(), null, System.currentTimeMillis(),
                context.metadataService().lookupPartition(committed.bucketId(), committed.objectKey()).shardId(), 1L
        )));
        collector.collectEligibleVersions();

        assertTrue(context.objectVersionRepository().findByBucketAndKey(committed.bucketId(), committed.objectKey()).stream()
                .anyMatch(version -> committed.manifestId().equals(version.manifestId())));
    }
}
