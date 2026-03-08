package com.mycloud.storage.api;

import java.util.Objects;

public record GetBucketLifecycleRequest(String bucketName) {
    public GetBucketLifecycleRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
    }
}
