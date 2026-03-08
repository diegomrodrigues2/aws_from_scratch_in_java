package com.mycloud.storage.api;

import com.mycloud.storage.model.ObjectVersion;

import java.util.List;
import java.util.Objects;

public record ListObjectVersionsResult(
        String bucketName,
        List<ObjectVersion> versions,
        boolean truncated,
        String nextKeyMarker
) {
    public ListObjectVersionsResult {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        versions = versions == null ? List.of() : List.copyOf(versions);
    }
}
