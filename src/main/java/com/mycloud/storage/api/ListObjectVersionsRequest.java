package com.mycloud.storage.api;

import java.util.Objects;

public record ListObjectVersionsRequest(
        String bucketName,
        String prefix,
        int maxKeys
) {
    public ListObjectVersionsRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        prefix = prefix == null ? "" : prefix;
        if (maxKeys <= 0) {
            maxKeys = 1_000;
        }
    }
}
