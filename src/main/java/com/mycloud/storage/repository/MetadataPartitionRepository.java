package com.mycloud.storage.repository;

import com.mycloud.storage.model.MetadataPartition;

import java.util.List;
import java.util.Optional;

public interface MetadataPartitionRepository {
    Optional<MetadataPartition> findByShard(String shardId);
    List<MetadataPartition> findByBucket(String bucketId);
    void save(MetadataPartition partition);
    void delete(String shardId);
}
