package com.mycloud.storage.api;

import java.util.Objects;

public record AbortMultipartUploadRequest(
        String bucketName,
        String objectKey,
        String uploadId
) {
    public AbortMultipartUploadRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(uploadId, "uploadId must not be null");
    }
}
