package com.mycloud.storage.api;

import com.mycloud.storage.model.ReplicationRule;

import java.util.List;
import java.util.Objects;

public record PutBucketReplicationRequest(
        String bucketName,
        List<ReplicationRule> rules
) {
    public PutBucketReplicationRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        rules = rules == null ? List.of() : List.copyOf(rules);
    }
}
