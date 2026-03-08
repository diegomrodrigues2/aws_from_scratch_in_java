package com.mycloud.storage.model;

import java.util.List;
import java.util.Objects;

public record ListObjectsV2Response(
        String bucketName,
        String prefix,
        String delimiter,
        int maxKeys,
        boolean truncated,
        String continuationToken,
        String nextContinuationToken,
        List<ObjectHead> contents,
        List<String> commonPrefixes,
        int keyCount
) {
    public ListObjectsV2Response {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
        prefix = prefix == null ? "" : prefix;
        delimiter = delimiter == null ? "" : delimiter;
        contents = contents == null ? List.of() : List.copyOf(contents);
        commonPrefixes = commonPrefixes == null ? List.of() : List.copyOf(commonPrefixes);
    }
}
