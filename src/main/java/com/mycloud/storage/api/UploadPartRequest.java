package com.mycloud.storage.api;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;

import java.util.Arrays;
import java.util.Objects;

public record UploadPartRequest(
        String bucketName,
        String objectKey,
        String uploadId,
        int partNumber,
        byte[] payload,
        ChecksumAlgorithm checksumAlgorithm,
        String expectedChecksum
) {
    public UploadPartRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(uploadId, "uploadId must not be null");
        if (partNumber < 1 || partNumber > 10_000) {
            throw new IllegalArgumentException("partNumber must be between 1 and 10000");
        }
        payload = payload == null ? new byte[0] : Arrays.copyOf(payload, payload.length);
    }

    @Override
    public byte[] payload() {
        return Arrays.copyOf(payload, payload.length);
    }
}
