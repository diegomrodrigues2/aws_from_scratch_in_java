package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.model.Partition;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Thread-safe in-memory implementation of PartitionRepository.
 * Requirements: 1.1, 3.1
 */
public final class InMemoryPartitionRepository implements PartitionRepository {

    /** partitionId → Partition */
    private final ConcurrentHashMap<String, Partition> store = new ConcurrentHashMap<>();

    @Override
    public List<Partition> findByTableId(String tableId) {
        return store.values().stream()
                .filter(p -> p.getTableId().equals(tableId))
                .collect(Collectors.toList());
    }

    @Override
    public Optional<Partition> findById(String partitionId) {
        return Optional.ofNullable(store.get(partitionId));
    }

    @Override
    public void save(Partition partition) {
        store.put(partition.getPartitionId(), partition);
    }

    @Override
    public void delete(String partitionId) {
        store.remove(partitionId);
    }
}
