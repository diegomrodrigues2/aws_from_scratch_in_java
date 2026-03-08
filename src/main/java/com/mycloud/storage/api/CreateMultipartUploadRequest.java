package com.mycloud.storage.api;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record CreateMultipartUploadRequest(
        String bucketName,
        String objectKey,
        Map<String, String> metadata,
        ChecksumAlgorithm checksumAlgorithm
) {
    public CreateMultipartUploadRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        metadata = metadata == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(metadata));
    }
}
