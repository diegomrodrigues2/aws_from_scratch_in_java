package com.mycloud.storage.api;

import java.util.Objects;

public record DeleteBucketResult(
        String bucketName,
        boolean deleted
) {
    public DeleteBucketResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
    }
}
