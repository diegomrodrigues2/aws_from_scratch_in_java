package com.mycloud.storage.api;

import com.mycloud.storage.model.ReplicationRule;

import java.util.List;
import java.util.Objects;

public record GetBucketReplicationResult(
        String bucketName,
        List<ReplicationRule> rules
) {
    public GetBucketReplicationResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        rules = rules == null ? List.of() : List.copyOf(rules);
    }
}
