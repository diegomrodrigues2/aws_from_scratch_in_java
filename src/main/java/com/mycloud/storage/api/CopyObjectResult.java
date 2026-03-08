package com.mycloud.storage.api;

import java.util.Objects;

public record CopyObjectResult(
        String destinationBucketName,
        String destinationKey,
        String versionId,
        String etag
) {
    public CopyObjectResult {
        Objects.requireNonNull(destinationBucketName, "destinationBucketName must not be null");
        Objects.requireNonNull(destinationKey, "destinationKey must not be null");
        Objects.requireNonNull(etag, "etag must not be null");
    }
}
