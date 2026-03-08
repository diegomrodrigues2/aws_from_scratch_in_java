package com.mycloud.storage.autoadmin;

import java.util.List;
import java.util.Objects;

public record KeyDistribution(
        String bucketId,
        String shardId,
        List<String> observedKeys
) {
    public KeyDistribution {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(shardId, "shardId must not be null");
        observedKeys = observedKeys == null ? List.of() : List.copyOf(observedKeys);
    }
}
