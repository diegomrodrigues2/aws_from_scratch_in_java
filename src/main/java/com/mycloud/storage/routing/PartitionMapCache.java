package com.mycloud.storage.routing;

import com.mycloud.storage.metadata.PartitionInfo;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

final class PartitionMapCache {

    private final ConcurrentHashMap<String, PartitionInfo> partitions = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> versions = new ConcurrentHashMap<>();

    PartitionInfo get(String cacheKey) {
        return partitions.get(cacheKey);
    }

    void put(String cacheKey, PartitionInfo partitionInfo, long version) {
        partitions.put(cacheKey, Objects.requireNonNull(partitionInfo, "partitionInfo must not be null"));
        versions.put(cacheKey, version);
    }

    void invalidateBucket(String bucketId) {
        partitions.keySet().removeIf(key -> key.startsWith(bucketId + "|"));
        versions.keySet().removeIf(key -> key.startsWith(bucketId + "|"));
    }

    Map<String, Long> versions() {
        return Map.copyOf(versions);
    }
}
