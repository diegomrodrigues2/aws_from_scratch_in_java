package com.mycloud.storage.api;

import java.util.Objects;

public record DeleteObjectResult(
        String bucketName,
        String objectKey,
        String versionId,
        boolean deleteMarkerCreated,
        boolean deleted
) {
    public DeleteObjectResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
    }
}
