package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.repository.LifecycleRuleRepository;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryLifecycleRuleRepository implements LifecycleRuleRepository {

    private final ConcurrentHashMap<String, LifecycleRule> store = new ConcurrentHashMap<>();

    @Override
    public List<LifecycleRule> findByBucket(String bucketId) {
        return store.values().stream()
                .filter(rule -> rule.bucketId().equals(bucketId))
                .sorted((left, right) -> left.ruleId().compareTo(right.ruleId()))
                .toList();
    }

    @Override
    public void save(LifecycleRule rule) {
        store.put(rule.ruleId(), rule);
    }

    @Override
    public void deleteByBucket(String bucketId) {
        store.values().removeIf(rule -> rule.bucketId().equals(bucketId));
    }
}
