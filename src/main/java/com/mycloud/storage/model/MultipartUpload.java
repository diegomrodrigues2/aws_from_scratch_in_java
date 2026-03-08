package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.MultipartUploadState;

import java.util.Map;
import java.util.Objects;

public record MultipartUpload(
        String uploadId,
        String bucketId,
        String objectKey,
        String tentativeVersionId,
        ChecksumAlgorithm checksumAlg,
        Map<String, String> metadataBlob,
        long initiatedAt,
        MultipartUploadState state
) {
    public MultipartUpload {
        Objects.requireNonNull(uploadId, "uploadId must not be null");
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        metadataBlob = metadataBlob == null ? Map.of() : Map.copyOf(metadataBlob);
        state = state == null ? MultipartUploadState.INITIATED : state;
    }
}
