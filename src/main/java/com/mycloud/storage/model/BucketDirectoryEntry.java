package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.BucketStatus;
import com.mycloud.storage.model.enums.VersioningState;

import java.util.Objects;

public record BucketDirectoryEntry(
        String bucketName,
        String bucketId,
        String ownerTenantId,
        String homeRegion,
        VersioningState versioningState,
        String lifecycleCfgRef,
        String replicationCfgRef,
        BucketStatus status,
        long createdAt
) {
    public BucketDirectoryEntry {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(ownerTenantId, "ownerTenantId must not be null");
        Objects.requireNonNull(homeRegion, "homeRegion must not be null");
        Objects.requireNonNull(versioningState, "versioningState must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
