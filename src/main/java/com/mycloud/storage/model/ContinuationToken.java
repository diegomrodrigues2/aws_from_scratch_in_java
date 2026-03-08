package com.mycloud.storage.model;

import java.util.Objects;

public record ContinuationToken(
        String bucketId,
        String prefix,
        String lastKeySeen,
        long snapshotTs
) {
    public ContinuationToken {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        prefix = prefix == null ? "" : prefix;
    }
}
