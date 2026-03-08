package com.mycloud.storage.api;

import java.util.Objects;

public record HeadBucketRequest(String bucketName) {
    public HeadBucketRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
    }
}
