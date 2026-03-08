package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.repository.ObjectVersionRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryObjectVersionRepository implements ObjectVersionRepository {

    private final ConcurrentHashMap<String, ObjectVersion> store = new ConcurrentHashMap<>();

    @Override
    public Optional<ObjectVersion> findByBucketKeyAndVersion(String bucketId, String objectKey, String versionId) {
        return Optional.ofNullable(store.get(key(bucketId, objectKey, versionId)));
    }

    @Override
    public List<ObjectVersion> findByBucketAndKey(String bucketId, String objectKey) {
        return store.values().stream()
                .filter(version -> version.bucketId().equals(bucketId) && version.objectKey().equals(objectKey))
                .sorted(Comparator.comparingLong(ObjectVersion::createdHlc).reversed())
                .toList();
    }

    @Override
    public List<ObjectVersion> findByState(String bucketId, ObjectVersionState state) {
        return store.values().stream()
                .filter(version -> version.bucketId().equals(bucketId) && version.state() == state)
                .sorted(Comparator.comparingLong(ObjectVersion::createdHlc))
                .toList();
    }

    @Override
    public void save(ObjectVersion version) {
        store.put(key(version.bucketId(), version.objectKey(), version.versionId()), version);
    }

    @Override
    public void delete(String bucketId, String objectKey, String versionId) {
        store.remove(key(bucketId, objectKey, versionId));
    }

    private String key(String bucketId, String objectKey, String versionId) {
        return bucketId + "|" + objectKey + "|" + versionId;
    }
}
