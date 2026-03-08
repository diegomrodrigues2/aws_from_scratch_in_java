package com.mycloud.storage.api;

import java.util.Objects;

public record CompleteMultipartUploadResult(
        String bucketName,
        String objectKey,
        String versionId,
        String etag
) {
    public CompleteMultipartUploadResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(etag, "etag must not be null");
    }
}
