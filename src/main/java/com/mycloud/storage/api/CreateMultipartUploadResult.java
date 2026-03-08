package com.mycloud.storage.api;

import java.util.Objects;

public record CreateMultipartUploadResult(
        String uploadId,
        String tentativeVersionId
) {
    public CreateMultipartUploadResult {
        Objects.requireNonNull(uploadId, "uploadId must not be null");
        Objects.requireNonNull(tentativeVersionId, "tentativeVersionId must not be null");
    }
}
