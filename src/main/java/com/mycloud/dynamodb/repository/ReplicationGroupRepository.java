package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.model.ReplicationGroup;

import java.util.Optional;

/**
 * Repository for ReplicationGroup persistence.
 * Requirements: 3.1
 */
public interface ReplicationGroupRepository {

    /** Returns the replication group with the given ID, or empty if not found. */
    Optional<ReplicationGroup> findById(String groupId);

    /** Persists (insert or replace) the given replication group. */
    void save(ReplicationGroup group);

    /** Removes the replication group with the given ID. No-op if not found. */
    void delete(String groupId);
}
