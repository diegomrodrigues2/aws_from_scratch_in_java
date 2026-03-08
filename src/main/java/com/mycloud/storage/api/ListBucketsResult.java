package com.mycloud.storage.api;

import com.mycloud.storage.model.BucketDirectoryEntry;

import java.util.List;

public record ListBucketsResult(List<BucketDirectoryEntry> buckets) {
    public ListBucketsResult {
        buckets = buckets == null ? List.of() : List.copyOf(buckets);
    }
}
