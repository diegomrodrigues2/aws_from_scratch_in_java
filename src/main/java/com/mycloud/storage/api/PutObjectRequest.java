package com.mycloud.storage.api;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.StorageClass;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record PutObjectRequest(
        String bucketName,
        String objectKey,
        byte[] payload,
        Map<String, String> metadata,
        Map<String, String> tags,
        String acl,
        ChecksumAlgorithm checksumAlgorithm,
        String expectedChecksum,
        String ifMatch,
        String ifNoneMatch,
        StorageClass storageClass
) {
    public PutObjectRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        payload = payload == null ? new byte[0] : Arrays.copyOf(payload, payload.length);
        metadata = metadata == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(metadata));
        tags = tags == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(tags));
        storageClass = storageClass == null ? StorageClass.STANDARD : storageClass;
    }

    @Override
    public byte[] payload() {
        return Arrays.copyOf(payload, payload.length);
    }
}
