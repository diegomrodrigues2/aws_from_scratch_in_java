package com.mycloud.storage.api;

import java.util.Objects;

public record ListObjectsV2Command(
        String bucketName,
        String prefix,
        String delimiter,
        int maxKeys,
        String continuationToken
) {
    public ListObjectsV2Command {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        prefix = prefix == null ? "" : prefix;
        delimiter = delimiter == null ? "" : delimiter;
        if (maxKeys <= 0 || maxKeys > 1_000) {
            maxKeys = 1_000;
        }
    }
}
