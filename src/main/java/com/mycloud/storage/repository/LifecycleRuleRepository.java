package com.mycloud.storage.repository;

import com.mycloud.storage.model.LifecycleRule;

import java.util.List;

public interface LifecycleRuleRepository {
    List<LifecycleRule> findByBucket(String bucketId);
    void save(LifecycleRule rule);
    void deleteByBucket(String bucketId);
}
