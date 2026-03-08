package com.mycloud.storage.api;

import java.util.Objects;

public record AbortMultipartUploadResult(
        String bucketName,
        String objectKey,
        String uploadId,
        boolean aborted
) {
    public AbortMultipartUploadResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(uploadId, "uploadId must not be null");
    }
}
