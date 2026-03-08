package com.mycloud.storage.api;

import com.mycloud.storage.model.BucketDirectoryEntry;

import java.util.Objects;

public record HeadBucketResult(BucketDirectoryEntry bucket) {
    public HeadBucketResult {
        Objects.requireNonNull(bucket, "bucket must not be null");
    }
}
