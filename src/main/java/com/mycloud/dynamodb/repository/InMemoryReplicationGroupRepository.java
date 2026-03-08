package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.model.ReplicationGroup;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe in-memory implementation of ReplicationGroupRepository.
 * Requirements: 3.1
 */
public final class InMemoryReplicationGroupRepository implements ReplicationGroupRepository {

    /** groupId → ReplicationGroup */
    private final ConcurrentHashMap<String, ReplicationGroup> store = new ConcurrentHashMap<>();

    @Override
    public Optional<ReplicationGroup> findById(String groupId) {
        return Optional.ofNullable(store.get(groupId));
    }

    @Override
    public void save(ReplicationGroup group) {
        store.put(group.getGroupId(), group);
    }

    @Override
    public void delete(String groupId) {
        store.remove(groupId);
    }
}
