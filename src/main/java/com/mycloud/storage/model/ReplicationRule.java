package com.mycloud.storage.model;

import java.util.Objects;

public record ReplicationRule(
        String ruleId,
        String sourceBucketId,
        String destinationBucketId,
        String destinationRegion,
        boolean enabled,
        String filterPrefix,
        boolean replicateDeleteMarkers,
        int maxRetries
) {
    public ReplicationRule {
        Objects.requireNonNull(ruleId, "ruleId must not be null");
        Objects.requireNonNull(sourceBucketId, "sourceBucketId must not be null");
        Objects.requireNonNull(destinationBucketId, "destinationBucketId must not be null");
        Objects.requireNonNull(destinationRegion, "destinationRegion must not be null");
        filterPrefix = filterPrefix == null ? "" : filterPrefix;
    }
}
