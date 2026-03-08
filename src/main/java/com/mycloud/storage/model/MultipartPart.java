package com.mycloud.storage.model;

import java.util.Objects;

public record MultipartPart(
        String uploadId,
        int partNumber,
        String tempManifestId,
        String etag,
        String checksum,
        long sizeBytes
) {
    public MultipartPart {
        Objects.requireNonNull(uploadId, "uploadId must not be null");
        Objects.requireNonNull(tempManifestId, "tempManifestId must not be null");
        if (partNumber < 1 || partNumber > 10_000) {
            throw new IllegalArgumentException("partNumber must be between 1 and 10000");
        }
    }
}
