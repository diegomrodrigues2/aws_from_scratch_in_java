package com.mycloud.storage.api;

import java.util.Objects;

public record DeleteBucketRequest(
        String bucketName,
        String tenantId
) {
    public DeleteBucketRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
    }
}
