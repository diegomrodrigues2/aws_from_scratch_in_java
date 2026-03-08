package com.mycloud.storage.integration;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.CompleteMultipartUploadRequest;
import com.mycloud.storage.api.CopyObjectRequest;
import com.mycloud.storage.api.CreateBucketRequest;
import com.mycloud.storage.api.CreateMultipartUploadRequest;
import com.mycloud.storage.api.DeleteBucketRequest;
import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.api.GetObjectRequest;
import com.mycloud.storage.api.HeadObjectRequest;
import com.mycloud.storage.api.ListObjectVersionsRequest;
import com.mycloud.storage.api.ListObjectsV2Command;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.api.UploadPartRequest;
import com.mycloud.storage.model.enums.StorageClass;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageIntegrationTest {

    @Test
    void completesCoreObjectLifecycleEndToEnd() {
        StorageServiceContext context = StorageTestSupport.createContext();
        context.storageApi().createBucket(new CreateBucketRequest("integration-bucket", "tenant-a", "sa-east-1"));

        context.storageApi().putObject(new PutObjectRequest(
                "integration-bucket", "docs/readme.txt", "payload".getBytes(StandardCharsets.UTF_8), Map.of("type", "text"),
                Map.of(), null, null, null, null, null, StorageClass.STANDARD
        ));

        assertEquals("docs/readme.txt", context.storageApi().headObject(new HeadObjectRequest(
                "integration-bucket", "docs/readme.txt", null
        )).head().objectKey());
        assertArrayEquals("payload".getBytes(StandardCharsets.UTF_8), context.storageApi().getObject(
                new GetObjectRequest("integration-bucket", "docs/readme.txt", null, null, null)
        ).payload());

        context.storageApi().deleteObject(new DeleteObjectRequest("integration-bucket", "docs/readme.txt", null));
        context.storageApi().deleteBucket(new DeleteBucketRequest("integration-bucket", "tenant-a"));
    }

    @Test
    void supportsVersioningMultipartListingCopyAndRangeReadsEndToEnd() {
        StorageServiceContext context = StorageTestSupport.createContext();
        context.storageApi().createBucket(new CreateBucketRequest("integration-source", "tenant-a", "sa-east-1"));
        context.storageApi().createBucket(new CreateBucketRequest("integration-destination", "tenant-a", "sa-east-1"));
        StorageTestSupport.enableVersioning(context, "integration-source");
        StorageTestSupport.enableVersioning(context, "integration-destination");

        var first = context.storageApi().putObject(new PutObjectRequest(
                "integration-source", "photos/2026/01/image.jpg", "v1".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));
        context.storageApi().putObject(new PutObjectRequest(
                "integration-source", "photos/2026/01/image.jpg", "v2".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));
        context.storageApi().deleteObject(new DeleteObjectRequest("integration-source", "photos/2026/01/image.jpg", null));

        assertEquals(3, context.storageApi().listObjectVersions(new ListObjectVersionsRequest(
                "integration-source", "photos/", 10
        )).versions().size());
        assertArrayEquals("v1".getBytes(StandardCharsets.UTF_8), context.storageApi().getObject(
                new GetObjectRequest("integration-source", "photos/2026/01/image.jpg", first.versionId(), null, null)
        ).payload());

        var upload = context.storageApi().createMultipartUpload(new CreateMultipartUploadRequest(
                "integration-destination", "videos/final.bin", null, null
        ));
        var part1 = context.storageApi().uploadPart(new UploadPartRequest(
                "integration-destination", "videos/final.bin", upload.uploadId(), 1, new byte[5 * 1024 * 1024], null, null
        ));
        var part2 = context.storageApi().uploadPart(new UploadPartRequest(
                "integration-destination", "videos/final.bin", upload.uploadId(), 2, "tail".getBytes(StandardCharsets.UTF_8), null, null
        ));
        context.storageApi().completeMultipartUpload(new CompleteMultipartUploadRequest(
                "integration-destination",
                "videos/final.bin",
                upload.uploadId(),
                List.of(
                        new CompleteMultipartUploadRequest.PartETag(1, part1.etag()),
                        new CompleteMultipartUploadRequest.PartETag(2, part2.etag())
                )
        ));

        context.storageApi().copyObject(new CopyObjectRequest(
                "integration-destination", "videos/final.bin", null, "integration-source", "archive/final-copy.bin",
                Map.of("copied", "true"), Map.of(), StorageClass.STANDARD
        ));

        var listing = context.storageApi().listObjectsV2(new ListObjectsV2Command("integration-source", "", "/", 10, null));
        var range = context.storageApi().getObject(new GetObjectRequest("integration-destination", "videos/final.bin", null, 5L, 4L));

        assertTrue(listing.commonPrefixes().contains("archive/"));
        assertEquals(206, range.statusCode());
        assertEquals(4, range.payload().length);
    }
}
