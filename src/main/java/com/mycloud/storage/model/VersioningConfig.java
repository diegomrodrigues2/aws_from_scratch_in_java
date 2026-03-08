package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.VersioningState;

import java.util.Objects;

public record VersioningConfig(
        String bucketId,
        VersioningState state,
        long updatedAt
) {
    public VersioningConfig {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(state, "state must not be null");
    }
}
