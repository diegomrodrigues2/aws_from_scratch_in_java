package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.Subnet;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * InMemory implementation of {@link SubnetRepository} backed by a {@link ConcurrentHashMap}.
 *
 * <p>Requirements: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1</p>
 */
public class InMemorySubnetRepository implements SubnetRepository {

    private final ConcurrentHashMap<String, Subnet> store = new ConcurrentHashMap<>();

    @Override
    public Optional<Subnet> findById(String subnetId) {
        return Optional.ofNullable(store.get(subnetId));
    }

    @Override
    public void save(Subnet subnet) {
        store.put(subnet.subnetId(), subnet);
    }

    @Override
    public void delete(String subnetId) {
        store.remove(subnetId);
    }

    @Override
    public List<Subnet> findByVirtualNetworkId(String virtualNetworkId) {
        return store.values().stream()
                .filter(s -> virtualNetworkId.equals(s.virtualNetworkId()))
                .collect(Collectors.toList());
    }

    @Override
    public List<Subnet> findByRouteDomainId(String routeDomainId) {
        return store.values().stream()
                .filter(s -> routeDomainId.equals(s.routeDomainId()))
                .collect(Collectors.toList());
    }

    @Override
    public List<Subnet> findByNetworkAclId(String networkAclId) {
        return store.values().stream()
                .filter(s -> networkAclId.equals(s.networkAclId()))
                .collect(Collectors.toList());
    }
}
