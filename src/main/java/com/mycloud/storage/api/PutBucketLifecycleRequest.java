package com.mycloud.storage.api;

import com.mycloud.storage.model.LifecycleRule;

import java.util.List;
import java.util.Objects;

public record PutBucketLifecycleRequest(
        String bucketName,
        List<LifecycleRule> rules
) {
    public PutBucketLifecycleRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        rules = rules == null ? List.of() : List.copyOf(rules);
    }
}
