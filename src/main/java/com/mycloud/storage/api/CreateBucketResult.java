package com.mycloud.storage.api;

import com.mycloud.storage.model.enums.BucketStatus;

import java.util.Objects;

public record CreateBucketResult(
        String bucketName,
        String bucketId,
        BucketStatus status
) {
    public CreateBucketResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
