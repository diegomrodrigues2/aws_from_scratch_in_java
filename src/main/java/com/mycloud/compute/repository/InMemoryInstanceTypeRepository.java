package com.mycloud.compute.repository;

import com.mycloud.compute.instance.InstanceType;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory, thread-safe implementation of {@link InstanceTypeRepository}.
 * Uses ConcurrentHashMap for O(1) lookup by typeId.
 * Requirements: 1.10
 */
public final class InMemoryInstanceTypeRepository implements InstanceTypeRepository {

    private final ConcurrentHashMap<String, InstanceType> store = new ConcurrentHashMap<>();

    @Override
    public Optional<InstanceType> findById(String typeId) {
        return Optional.ofNullable(store.get(typeId));
    }

    @Override
    public List<InstanceType> findAll() {
        return List.copyOf(store.values());
    }

    @Override
    public void save(InstanceType instanceType) {
        store.put(instanceType.typeId(), instanceType);
    }

    @Override
    public void delete(String typeId) {
        store.remove(typeId);
    }
}
