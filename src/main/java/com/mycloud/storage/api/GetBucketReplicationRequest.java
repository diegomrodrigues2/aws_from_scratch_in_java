package com.mycloud.storage.api;

import java.util.Objects;

public record GetBucketReplicationRequest(String bucketName) {
    public GetBucketReplicationRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
    }
}
