package com.mycloud.storage.repository;

import com.mycloud.storage.model.ReplicationRule;

import java.util.List;

public interface ReplicationRuleRepository {
    List<ReplicationRule> findBySourceBucket(String sourceBucketId);
    void save(ReplicationRule rule);
    void deleteBySourceBucket(String sourceBucketId);
}
