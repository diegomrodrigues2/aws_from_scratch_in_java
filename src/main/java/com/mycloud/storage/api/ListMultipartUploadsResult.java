package com.mycloud.storage.api;

import com.mycloud.storage.model.MultipartUpload;

import java.util.List;
import java.util.Objects;

public record ListMultipartUploadsResult(
        String bucketName,
        List<MultipartUpload> uploads
) {
    public ListMultipartUploadsResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        uploads = uploads == null ? List.of() : List.copyOf(uploads);
    }
}
