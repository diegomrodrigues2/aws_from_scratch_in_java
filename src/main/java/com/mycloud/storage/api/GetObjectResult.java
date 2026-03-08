package com.mycloud.storage.api;

import java.util.Arrays;
import java.util.Objects;

public record GetObjectResult(
        String bucketName,
        String objectKey,
        String versionId,
        byte[] payload,
        String etag,
        String checksumValue,
        long sizeBytes,
        int statusCode,
        long rangeStart,
        long rangeEnd
) {
    public GetObjectResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        payload = payload == null ? new byte[0] : Arrays.copyOf(payload, payload.length);
        Objects.requireNonNull(etag, "etag must not be null");
        if (statusCode <= 0) {
            statusCode = 200;
        }
    }

    @Override
    public byte[] payload() {
        return Arrays.copyOf(payload, payload.length);
    }
}
