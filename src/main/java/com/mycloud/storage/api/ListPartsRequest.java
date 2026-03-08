package com.mycloud.storage.api;

import java.util.Objects;

public record ListPartsRequest(
        String bucketName,
        String objectKey,
        String uploadId
) {
    public ListPartsRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(uploadId, "uploadId must not be null");
    }
}
