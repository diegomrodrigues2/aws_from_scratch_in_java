package com.mycloud.storage.api;

import java.util.List;
import java.util.Objects;

public record DeleteObjectsRequest(
        String bucketName,
        List<DeleteObjectRequest> objects
) {
    public DeleteObjectsRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        objects = objects == null ? List.of() : List.copyOf(objects);
    }
}
