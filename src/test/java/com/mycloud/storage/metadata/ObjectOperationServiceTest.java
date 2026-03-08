package com.mycloud.storage.metadata;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.api.GetObjectRequest;
import com.mycloud.storage.api.HeadObjectRequest;
import com.mycloud.storage.api.ListObjectVersionsRequest;
import com.mycloud.storage.api.ListObjectsV2Command;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.exception.NoSuchKeyException;
import com.mycloud.storage.exception.PreconditionFailedException;
import com.mycloud.storage.model.enums.StorageClass;
import com.mycloud.storage.operation.PartitionContext;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObjectOperationServiceTest {

    @Test
    void putsGetsHeadsAndDeletesObjectsWithVersioning() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "objects-bucket");
        StorageTestSupport.enableVersioning(context, "objects-bucket");
        PartitionContext partitionContext = StorageTestSupport.partitionContext(context, "objects-bucket", "docs/readme.txt");

        var firstWrite = context.objectOperationService().putObject(new PutObjectRequest(
                "objects-bucket",
                "docs/readme.txt",
                "v1".getBytes(StandardCharsets.UTF_8),
                Map.of("content-type", "text/plain"),
                Map.of("env", "test"),
                null,
                null,
                null,
                null,
                null,
                StorageClass.STANDARD
        ), partitionContext);
        context.objectOperationService().putObject(new PutObjectRequest(
                "objects-bucket",
                "docs/readme.txt",
                "v2".getBytes(StandardCharsets.UTF_8),
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                firstWrite.etag(),
                null,
                StorageClass.STANDARD
        ), partitionContext);

        var getResult = context.objectOperationService().getObject(
                new GetObjectRequest("objects-bucket", "docs/readme.txt", null, 0L, 2L),
                partitionContext
        );
        var headResult = context.objectOperationService().headObject(
                new HeadObjectRequest("objects-bucket", "docs/readme.txt", null),
                partitionContext
        );

        assertArrayEquals("v2".getBytes(StandardCharsets.UTF_8), getResult.payload());
        assertEquals(206, getResult.statusCode());
        assertEquals("docs/readme.txt", headResult.head().objectKey());

        var deleteResult = context.objectOperationService().deleteObject(
                new DeleteObjectRequest("objects-bucket", "docs/readme.txt", null),
                partitionContext
        );

        assertTrue(deleteResult.deleteMarkerCreated());
        assertEquals(3, context.storageApi().listObjectVersions(new ListObjectVersionsRequest("objects-bucket", "docs", 10)).versions().size());
        assertThrows(NoSuchKeyException.class, () -> context.objectOperationService().getObject(
                new GetObjectRequest("objects-bucket", "docs/readme.txt", null, null, null),
                partitionContext
        ));
    }

    @Test
    void enforcesConditionalWritesAndLexicographicListing() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "listing-bucket");
        PartitionContext contextA = StorageTestSupport.partitionContext(context, "listing-bucket", "a/1.txt");

        context.objectOperationService().putObject(new PutObjectRequest(
                "listing-bucket", "a/1.txt", "1".getBytes(StandardCharsets.UTF_8), null, null, null, null, null, null, null, StorageClass.STANDARD
        ), contextA);
        context.objectOperationService().putObject(new PutObjectRequest(
                "listing-bucket", "a/2.txt", "2".getBytes(StandardCharsets.UTF_8), null, null, null, null, null, null, null, StorageClass.STANDARD
        ), StorageTestSupport.partitionContext(context, "listing-bucket", "a/2.txt"));
        context.objectOperationService().putObject(new PutObjectRequest(
                "listing-bucket", "b/1.txt", "3".getBytes(StandardCharsets.UTF_8), null, null, null, null, null, null, null, StorageClass.STANDARD
        ), StorageTestSupport.partitionContext(context, "listing-bucket", "b/1.txt"));

        assertThrows(PreconditionFailedException.class, () -> context.objectOperationService().putObject(new PutObjectRequest(
                "listing-bucket", "a/1.txt", "x".getBytes(StandardCharsets.UTF_8), null, null, null, null, null, null, "*", StorageClass.STANDARD
        ), contextA));

        var listResult = context.storageApi().listObjectsV2(new ListObjectsV2Command("listing-bucket", "a/", "/", 1, null));

        assertEquals(1, listResult.keyCount());
        assertEquals("a/1.txt", listResult.contents().get(0).objectKey());
        assertTrue(listResult.truncated());
    }
}
