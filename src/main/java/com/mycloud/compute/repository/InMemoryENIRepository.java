package com.mycloud.compute.repository;

import com.mycloud.compute.network.ENI;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-memory, thread-safe implementation of {@link ENIRepository}.
 * Uses ConcurrentHashMap for O(1) lookup by eniId.
 * Requirements: 5.2
 */
public final class InMemoryENIRepository implements ENIRepository {

    private final ConcurrentHashMap<String, ENI> store = new ConcurrentHashMap<>();

    @Override
    public Optional<ENI> findById(String eniId) {
        return Optional.ofNullable(store.get(eniId));
    }

    @Override
    public List<ENI> findBySubnetId(String subnetId) {
        return store.values().stream()
                .filter(e -> e.subnetId().equals(subnetId))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<ENI> findByInstanceId(String instanceId) {
        return store.values().stream()
                .filter(e -> instanceId.equals(e.instanceId()))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<ENI> findByVpcId(String vpcId) {
        return store.values().stream()
                .filter(e -> e.vpcId().equals(vpcId))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public void save(ENI eni) {
        store.put(eni.eniId(), eni);
    }

    @Override
    public void delete(String eniId) {
        store.remove(eniId);
    }
}
