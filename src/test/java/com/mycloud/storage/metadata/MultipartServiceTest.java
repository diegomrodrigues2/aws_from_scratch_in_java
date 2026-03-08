package com.mycloud.storage.metadata;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.api.AbortMultipartUploadRequest;
import com.mycloud.storage.api.CompleteMultipartUploadRequest;
import com.mycloud.storage.api.CreateMultipartUploadRequest;
import com.mycloud.storage.api.GetObjectRequest;
import com.mycloud.storage.api.ListMultipartUploadsRequest;
import com.mycloud.storage.api.ListPartsRequest;
import com.mycloud.storage.api.UploadPartRequest;
import com.mycloud.storage.exception.InvalidPartOrderException;
import com.mycloud.storage.exception.NoSuchKeyException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MultipartServiceTest {

    @Test
    void createsUploadsListsAndCompletesMultipartUploads() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "multipart-bucket");

        var upload = context.multipartService().createMultipartUpload(new CreateMultipartUploadRequest(
                "multipart-bucket",
                "archive.bin",
                Map.of("x-amz-meta", "yes"),
                null
        ));
        var part1 = context.multipartService().uploadPart(new UploadPartRequest(
                "multipart-bucket", "archive.bin", upload.uploadId(), 1, new byte[5 * 1024 * 1024], null, null
        ));
        var part2 = context.multipartService().uploadPart(new UploadPartRequest(
                "multipart-bucket", "archive.bin", upload.uploadId(), 2, "tail".getBytes(), null, null
        ));

        assertEquals(2, context.multipartService().listParts(new ListPartsRequest(
                "multipart-bucket",
                "archive.bin",
                upload.uploadId()
        )).parts().size());
        assertEquals(1, context.multipartService().listMultipartUploads(new ListMultipartUploadsRequest("multipart-bucket")).uploads().size());
        assertThrows(NoSuchKeyException.class, () -> context.storageApi().getObject(
                new GetObjectRequest("multipart-bucket", "archive.bin", null, null, null)));

        context.multipartService().completeMultipartUpload(new CompleteMultipartUploadRequest(
                "multipart-bucket",
                "archive.bin",
                upload.uploadId(),
                List.of(
                        new CompleteMultipartUploadRequest.PartETag(1, part1.etag()),
                        new CompleteMultipartUploadRequest.PartETag(2, part2.etag())
                )
        ));

        assertEquals((5 * 1024 * 1024) + 4, context.storageApi().getObject(
                new GetObjectRequest("multipart-bucket", "archive.bin", null, null, null)).payload().length);
    }

    @Test
    void rejectsOutOfOrderCompletionAndSupportsAbort() {
        StorageServiceContext context = StorageTestSupport.createContext();
        StorageTestSupport.createBucket(context, "multipart-order");

        var upload = context.multipartService().createMultipartUpload(new CreateMultipartUploadRequest(
                "multipart-order", "ordered.bin", null, null
        ));
        var part1 = context.multipartService().uploadPart(new UploadPartRequest(
                "multipart-order", "ordered.bin", upload.uploadId(), 1, "one".getBytes(), null, null
        ));
        var part2 = context.multipartService().uploadPart(new UploadPartRequest(
                "multipart-order", "ordered.bin", upload.uploadId(), 2, "two".getBytes(), null, null
        ));

        assertThrows(InvalidPartOrderException.class, () -> context.multipartService().completeMultipartUpload(
                new CompleteMultipartUploadRequest(
                        "multipart-order",
                        "ordered.bin",
                        upload.uploadId(),
                        List.of(
                                new CompleteMultipartUploadRequest.PartETag(2, part2.etag()),
                                new CompleteMultipartUploadRequest.PartETag(1, part1.etag())
                        )
                )));

        context.multipartService().abortMultipartUpload(new AbortMultipartUploadRequest(
                "multipart-order",
                "ordered.bin",
                upload.uploadId()
        ));
        assertEquals(0, context.multipartService().listMultipartUploads(new ListMultipartUploadsRequest("multipart-order")).uploads().size());
    }
}
