package com.mycloud.storage.api;

import java.util.Objects;

public record CreateBucketRequest(
        String bucketName,
        String ownerTenantId,
        String homeRegion
) {
    public CreateBucketRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(ownerTenantId, "ownerTenantId must not be null");
        Objects.requireNonNull(homeRegion, "homeRegion must not be null");
    }
}
