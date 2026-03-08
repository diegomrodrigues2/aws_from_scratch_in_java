package com.mycloud.storage.api;

import java.util.List;
import java.util.Objects;

public record CompleteMultipartUploadRequest(
        String bucketName,
        String objectKey,
        String uploadId,
        List<PartETag> parts
) {
    public CompleteMultipartUploadRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(uploadId, "uploadId must not be null");
        parts = parts == null ? List.of() : List.copyOf(parts);
    }

    public record PartETag(int partNumber, String etag) {
        public PartETag {
            if (partNumber < 1 || partNumber > 10_000) {
                throw new IllegalArgumentException("partNumber must be between 1 and 10000");
            }
            Objects.requireNonNull(etag, "etag must not be null");
        }
    }
}
