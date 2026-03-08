package com.mycloud.storage.api;

import java.util.Objects;

public record DeleteObjectRequest(
        String bucketName,
        String objectKey,
        String versionId
) {
    public DeleteObjectRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
    }
}
