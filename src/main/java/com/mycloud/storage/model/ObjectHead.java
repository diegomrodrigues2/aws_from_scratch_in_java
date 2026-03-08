package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.StorageClass;

import java.util.Objects;

public record ObjectHead(
        String bucketId,
        String objectKey,
        String currentVersionId,
        boolean deletedCurrent,
        String etag,
        ChecksumAlgorithm checksumAlg,
        String checksumValue,
        long sizeBytes,
        StorageClass storageClass,
        long lastModifiedHlc
) {
    public ObjectHead {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(storageClass, "storageClass must not be null");
    }
}
