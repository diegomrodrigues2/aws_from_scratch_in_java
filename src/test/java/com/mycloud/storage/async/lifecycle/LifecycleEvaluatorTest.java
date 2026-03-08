package com.mycloud.storage.async.lifecycle;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.model.enums.StorageClass;
import com.mycloud.storage.operation.PartitionContext;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LifecycleEvaluatorTest {

    @Test
    void transitionsExpiresCurrentAndMarksNonCurrentVersions() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "lifecycle-bucket");
        StorageTestSupport.enableVersioning(context, "lifecycle-bucket");
        PartitionContext partitionContext = StorageTestSupport.partitionContext(context, "lifecycle-bucket", "docs/file.txt");

        context.objectOperationService().putObject(new PutObjectRequest(
                "lifecycle-bucket", "docs/file.txt", "v1".getBytes(StandardCharsets.UTF_8), null, Map.of("tier", "archive"),
                null, null, null, null, null, StorageClass.STANDARD
        ), partitionContext);
        context.objectOperationService().putObject(new PutObjectRequest(
                "lifecycle-bucket", "docs/file.txt", "v2".getBytes(StandardCharsets.UTF_8), null, Map.of("tier", "archive"),
                null, null, null, null, null, StorageClass.STANDARD
        ), partitionContext);

        List<ObjectVersion> versions = context.objectVersionRepository().findByBucketAndKey(
                context.bucketDirectory().requireActiveBucket("lifecycle-bucket").bucketId(),
                "docs/file.txt"
        );
        long oldTimestamp = System.currentTimeMillis() - (5L * 24 * 60 * 60 * 1_000);
        for (ObjectVersion version : versions) {
            context.objectVersionRepository().save(new ObjectVersion(
                    version.bucketId(), version.objectKey(), version.versionId(), version.state(), version.manifestId(),
                    version.deleteMarker(), version.metadataBlob(), version.tagsBlob(), version.aclBlobOrRef(),
                    oldTimestamp, version.sourceRegion(), ReplicationStatus.COMPLETED, version.etag(),
                    version.checksumAlgorithm(), version.checksumValue(), version.sizeBytes(), version.storageClass(), version.sourceVersionId()
            ));
        }
        ObjectHead head = context.objectHeadRepository().findByBucketAndKey(
                versions.get(0).bucketId(),
                "docs/file.txt"
        ).orElseThrow();
        context.objectHeadRepository().save(new ObjectHead(
                head.bucketId(), head.objectKey(), head.currentVersionId(), head.deletedCurrent(), head.etag(),
                head.checksumAlg(), head.checksumValue(), head.sizeBytes(), head.storageClass(), oldTimestamp
        ));

        context.bucketDirectory().putBucketLifecycleConfiguration("lifecycle-bucket", List.of(new LifecycleRule(
                "rule-1",
                versions.get(0).bucketId(),
                true,
                "docs/",
                Map.of("tier", "archive"),
                List.of(new LifecycleRule.Transition(1, StorageClass.GLACIER)),
                2,
                1
        )));

        context.lifecycleEvaluator().evaluate(versions.get(0).bucketId());

        assertEquals(1, context.lifecycleEvaluator().transitionQueue().size());
        assertEquals(1, context.lifecycleEvaluator().expireCurrentQueue().size());
        assertEquals(1, context.lifecycleEvaluator().expireNonCurrentQueue().size());
        assertTrue(context.objectHeadRepository().findByBucketAndKey(versions.get(0).bucketId(), "docs/file.txt").orElseThrow().deletedCurrent());
    }

    @Test
    void ignoresVersionsPendingReplication() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "lifecycle-pending");
        PartitionContext partitionContext = StorageTestSupport.partitionContext(context, "lifecycle-pending", "docs/pending.txt");

        context.objectOperationService().putObject(new PutObjectRequest(
                "lifecycle-pending", "docs/pending.txt", "v1".getBytes(StandardCharsets.UTF_8), null, Map.of(),
                null, null, null, null, null, StorageClass.STANDARD
        ), partitionContext);
        ObjectVersion version = context.objectVersionRepository().findByBucketAndKey(
                context.bucketDirectory().requireActiveBucket("lifecycle-pending").bucketId(),
                "docs/pending.txt"
        ).get(0);
        context.objectVersionRepository().save(new ObjectVersion(
                version.bucketId(), version.objectKey(), version.versionId(), version.state(), version.manifestId(), version.deleteMarker(),
                version.metadataBlob(), version.tagsBlob(), version.aclBlobOrRef(),
                System.currentTimeMillis() - (5L * 24 * 60 * 60 * 1_000), version.sourceRegion(), ReplicationStatus.PENDING,
                version.etag(), version.checksumAlgorithm(), version.checksumValue(), version.sizeBytes(), version.storageClass(), version.sourceVersionId()
        ));
        context.bucketDirectory().putBucketLifecycleConfiguration("lifecycle-pending", List.of(new LifecycleRule(
                "rule-pending",
                version.bucketId(),
                true,
                "docs/",
                Map.of(),
                List.of(new LifecycleRule.Transition(1, StorageClass.GLACIER)),
                1,
                1
        )));

        context.lifecycleEvaluator().evaluate(version.bucketId());

        assertTrue(context.lifecycleEvaluator().transitionQueue().isEmpty());
        assertTrue(context.lifecycleEvaluator().expireCurrentQueue().isEmpty());
    }
}
