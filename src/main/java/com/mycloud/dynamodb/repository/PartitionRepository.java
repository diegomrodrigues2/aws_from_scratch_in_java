package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.model.Partition;

import java.util.List;
import java.util.Optional;

/**
 * Repository for Partition persistence.
 * Requirements: 1.1, 3.1
 */
public interface PartitionRepository {

    /** Returns all partitions belonging to the given table. */
    List<Partition> findByTableId(String tableId);

    /** Returns the partition with the given ID, or empty if not found. */
    Optional<Partition> findById(String partitionId);

    /** Persists (insert or replace) the given partition. */
    void save(Partition partition);

    /** Removes the partition with the given ID. No-op if not found. */
    void delete(String partitionId);
}
