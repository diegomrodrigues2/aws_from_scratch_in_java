package com.mycloud.storage.async.replication;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.api.GetObjectRequest;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.ReplicationRule;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.model.enums.StorageClass;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class ReplicationWorkerTest {

    @Test
    void replicatesObjectsAndRemainsIdempotent() {
        StorageServiceContext context = StorageTestSupport.createContext();
        var source = StorageTestSupport.createBucket(context, "replication-source");
        var destination = StorageTestSupport.createBucket(context, "replication-destination");
        StorageTestSupport.enableVersioning(context, source.bucketName());
        StorageTestSupport.enableVersioning(context, destination.bucketName());
        context.bucketDirectory().putBucketReplication(source.bucketName(), List.of(new ReplicationRule(
                "rule-1", source.bucketId(), destination.bucketId(), destination.homeRegion(), true, "", true, 2
        )));

        var write = context.storageApi().putObject(new PutObjectRequest(
                source.bucketName(), "docs/report.txt", "payload".getBytes(StandardCharsets.UTF_8), Map.of(), Map.of(),
                null, null, null, null, null, StorageClass.STANDARD
        ));

        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8), context.storageApi().getObject(
                new GetObjectRequest(destination.bucketName(), "docs/report.txt", null, null, null)
        ).payload());

        context.replicationWorker().replicateObject(source.bucketId(), "docs/report.txt", write.versionId(), destination.bucketId());
        List<ObjectVersion> destinationVersions = context.objectVersionRepository().findByBucketAndKey(destination.bucketId(), "docs/report.txt");

        assertEquals(1, destinationVersions.size());
        assertEquals(write.versionId(), destinationVersions.get(0).sourceVersionId());
        assertEquals(ReplicationStatus.COMPLETED, context.objectVersionRepository().findByBucketAndKey(source.bucketId(), "docs/report.txt").get(0).replicationStatus());
    }

    @Test
    void skipsSpecificVersionDeletesAndReplicatesDeleteMarkersWhenConfigured() {
        StorageServiceContext context = StorageTestSupport.createContext();
        var source = StorageTestSupport.createBucket(context, "replication-delete-source");
        var destination = StorageTestSupport.createBucket(context, "replication-delete-destination");
        StorageTestSupport.enableVersioning(context, source.bucketName());
        StorageTestSupport.enableVersioning(context, destination.bucketName());
        context.bucketDirectory().putBucketReplication(source.bucketName(), List.of(new ReplicationRule(
                "rule-2", source.bucketId(), destination.bucketId(), destination.homeRegion(), true, "", true, 2
        )));

        var first = context.storageApi().putObject(new PutObjectRequest(
                source.bucketName(), "docs/delete.txt", "payload".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));
        context.storageApi().putObject(new PutObjectRequest(
                source.bucketName(), "docs/delete.txt", "payload-v2".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));
        context.storageApi().deleteObject(new DeleteObjectRequest(source.bucketName(), "docs/delete.txt", first.versionId()));

        assertEquals(2, context.objectVersionRepository().findByBucketAndKey(destination.bucketId(), "docs/delete.txt").size());

        context.storageApi().deleteObject(new DeleteObjectRequest(source.bucketName(), "docs/delete.txt", null));

        assertEquals(3, context.objectVersionRepository().findByBucketAndKey(destination.bucketId(), "docs/delete.txt").size());
    }
}
