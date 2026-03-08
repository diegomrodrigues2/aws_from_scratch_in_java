package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.ReplicationRule;
import com.mycloud.storage.repository.ReplicationRuleRepository;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryReplicationRuleRepository implements ReplicationRuleRepository {

    private final ConcurrentHashMap<String, ReplicationRule> store = new ConcurrentHashMap<>();

    @Override
    public List<ReplicationRule> findBySourceBucket(String sourceBucketId) {
        return store.values().stream()
                .filter(rule -> rule.sourceBucketId().equals(sourceBucketId))
                .sorted((left, right) -> left.ruleId().compareTo(right.ruleId()))
                .toList();
    }

    @Override
    public void save(ReplicationRule rule) {
        store.put(rule.ruleId(), rule);
    }

    @Override
    public void deleteBySourceBucket(String sourceBucketId) {
        store.values().removeIf(rule -> rule.sourceBucketId().equals(sourceBucketId));
    }
}
