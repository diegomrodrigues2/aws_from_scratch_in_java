package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.MetadataPartition;
import com.mycloud.storage.repository.MetadataPartitionRepository;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryMetadataPartitionRepository implements MetadataPartitionRepository {

    private final ConcurrentHashMap<String, MetadataPartition> store = new ConcurrentHashMap<>();

    @Override
    public Optional<MetadataPartition> findByShard(String shardId) {
        return Optional.ofNullable(store.get(shardId));
    }

    @Override
    public List<MetadataPartition> findByBucket(String bucketId) {
        return store.values().stream()
                .filter(partition -> partition.bucketId().equals(bucketId))
                .sorted((left, right) -> left.rangeStart().compareTo(right.rangeStart()))
                .toList();
    }

    @Override
    public void save(MetadataPartition partition) {
        store.put(partition.shardId(), partition);
    }

    @Override
    public void delete(String shardId) {
        store.remove(shardId);
    }
}
