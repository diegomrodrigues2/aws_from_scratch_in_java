package com.mycloud.storage.api;

import java.util.Objects;

public record GetObjectRequest(
        String bucketName,
        String objectKey,
        String versionId,
        Long rangeStart,
        Long rangeLength
) {
    public GetObjectRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
    }
}
