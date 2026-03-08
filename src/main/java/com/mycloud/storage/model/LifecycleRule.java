package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.StorageClass;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record LifecycleRule(
        String ruleId,
        String bucketId,
        boolean enabled,
        String filterPrefix,
        Map<String, String> filterTags,
        List<Transition> transitions,
        int expirationDays,
        int noncurrentVersionExpirationDays
) {
    public LifecycleRule {
        Objects.requireNonNull(ruleId, "ruleId must not be null");
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        filterPrefix = filterPrefix == null ? "" : filterPrefix;
        filterTags = filterTags == null ? Map.of() : Map.copyOf(filterTags);
        transitions = transitions == null ? List.of() : List.copyOf(transitions);
    }

    public record Transition(int days, StorageClass targetStorageClass) {
        public Transition {
            if (days < 0) {
                throw new IllegalArgumentException("days must be >= 0");
            }
            Objects.requireNonNull(targetStorageClass, "targetStorageClass must not be null");
        }
    }
}
