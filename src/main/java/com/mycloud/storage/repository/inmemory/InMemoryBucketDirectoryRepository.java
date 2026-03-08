package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.repository.BucketDirectoryRepository;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryBucketDirectoryRepository implements BucketDirectoryRepository {

    private final ConcurrentHashMap<String, BucketDirectoryEntry> store = new ConcurrentHashMap<>();

    @Override
    public Optional<BucketDirectoryEntry> findByName(String bucketName) {
        return Optional.ofNullable(store.get(bucketName));
    }

    @Override
    public Optional<BucketDirectoryEntry> findByBucketId(String bucketId) {
        return store.values().stream()
                .filter(entry -> entry.bucketId().equals(bucketId))
                .findFirst();
    }

    @Override
    public List<BucketDirectoryEntry> findByOwner(String tenantId) {
        return store.values().stream()
                .filter(entry -> entry.ownerTenantId().equals(tenantId))
                .sorted((left, right) -> left.bucketName().compareTo(right.bucketName()))
                .toList();
    }

    @Override
    public void save(BucketDirectoryEntry entry) {
        store.put(entry.bucketName(), entry);
    }

    @Override
    public void delete(String bucketName) {
        store.remove(bucketName);
    }

    @Override
    public boolean existsByName(String bucketName) {
        return store.containsKey(bucketName);
    }
}
