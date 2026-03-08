package com.mycloud.storage.api;

import java.util.Objects;

public record UploadPartResult(
        String uploadId,
        int partNumber,
        String etag,
        String checksum
) {
    public UploadPartResult {
        Objects.requireNonNull(uploadId, "uploadId must not be null");
        Objects.requireNonNull(etag, "etag must not be null");
    }
}
