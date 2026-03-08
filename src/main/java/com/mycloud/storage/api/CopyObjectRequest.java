package com.mycloud.storage.api;

import com.mycloud.storage.model.enums.StorageClass;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record CopyObjectRequest(
        String sourceBucketName,
        String sourceKey,
        String sourceVersionId,
        String destinationBucketName,
        String destinationKey,
        Map<String, String> metadataOverride,
        Map<String, String> tagsOverride,
        StorageClass storageClass
) {
    public CopyObjectRequest {
        Objects.requireNonNull(sourceBucketName, "sourceBucketName must not be null");
        Objects.requireNonNull(sourceKey, "sourceKey must not be null");
        Objects.requireNonNull(destinationBucketName, "destinationBucketName must not be null");
        Objects.requireNonNull(destinationKey, "destinationKey must not be null");
        metadataOverride = metadataOverride == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(metadataOverride));
        tagsOverride = tagsOverride == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(tagsOverride));
        storageClass = storageClass == null ? StorageClass.STANDARD : storageClass;
    }
}
