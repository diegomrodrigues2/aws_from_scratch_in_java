package com.mycloud.storage.api;

import java.util.Objects;

public record GetBucketVersioningRequest(String bucketName) {
    public GetBucketVersioningRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
    }
}
