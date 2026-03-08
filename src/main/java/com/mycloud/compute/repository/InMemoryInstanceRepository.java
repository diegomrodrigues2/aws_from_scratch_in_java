package com.mycloud.compute.repository;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.lifecycle.InstanceState;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-memory, thread-safe implementation of {@link InstanceRepository}.
 * Uses ConcurrentHashMap for O(1) lookup by InstanceId.
 * Requirements: 1.4, NF-1.2
 */
public final class InMemoryInstanceRepository implements InstanceRepository {

    private final ConcurrentHashMap<String, InstanceAggregate> store = new ConcurrentHashMap<>();

    @Override
    public Optional<InstanceAggregate> findById(InstanceId instanceId) {
        return Optional.ofNullable(store.get(instanceId.getValue()));
    }

    @Override
    public List<InstanceAggregate> findByAccountId(String accountId) {
        return store.values().stream()
                .filter(i -> i.getAccountId().equals(accountId))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<InstanceAggregate> findByVpcId(String vpcId) {
        return store.values().stream()
                .filter(i -> vpcId.equals(i.getVpcId()))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<InstanceAggregate> findByState(InstanceState state) {
        return store.values().stream()
                .filter(i -> i.getState() == state)
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<InstanceAggregate> findByTags(Map<String, String> tags) {
        if (tags == null || tags.isEmpty()) {
            return List.copyOf(store.values());
        }
        return store.values().stream()
                .filter(i -> i.getTags().entrySet().containsAll(tags.entrySet()))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public void save(InstanceAggregate instance) {
        store.put(instance.getInstanceId().getValue(), instance);
    }

    @Override
    public void delete(InstanceId instanceId) {
        store.remove(instanceId.getValue());
    }
}
