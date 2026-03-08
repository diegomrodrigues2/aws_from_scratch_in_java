package com.mycloud.storage.api;

import com.mycloud.storage.model.enums.VersioningState;

import java.util.Objects;

public record PutBucketVersioningRequest(
        String bucketName,
        VersioningState state
) {
    public PutBucketVersioningRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(state, "state must not be null");
    }
}
