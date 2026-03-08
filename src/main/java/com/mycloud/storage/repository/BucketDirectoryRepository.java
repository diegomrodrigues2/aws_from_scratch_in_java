package com.mycloud.storage.repository;

import com.mycloud.storage.model.BucketDirectoryEntry;

import java.util.List;
import java.util.Optional;

public interface BucketDirectoryRepository {
    Optional<BucketDirectoryEntry> findByName(String bucketName);
    Optional<BucketDirectoryEntry> findByBucketId(String bucketId);
    List<BucketDirectoryEntry> findByOwner(String tenantId);
    void save(BucketDirectoryEntry entry);
    void delete(String bucketName);
    boolean existsByName(String bucketName);
}
