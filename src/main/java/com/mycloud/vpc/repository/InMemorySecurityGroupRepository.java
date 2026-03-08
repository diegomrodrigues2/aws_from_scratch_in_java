package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.SecurityGroup;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * InMemory implementation of {@link SecurityGroupRepository} backed by a {@link ConcurrentHashMap}.
 *
 * <p>Requirements: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1</p>
 */
public class InMemorySecurityGroupRepository implements SecurityGroupRepository {

    private final ConcurrentHashMap<String, SecurityGroup> store = new ConcurrentHashMap<>();

    @Override
    public Optional<SecurityGroup> findById(String securityGroupId) {
        return Optional.ofNullable(store.get(securityGroupId));
    }

    @Override
    public void save(SecurityGroup sg) {
        store.put(sg.securityGroupId(), sg);
    }

    @Override
    public void delete(String securityGroupId) {
        store.remove(securityGroupId);
    }

    @Override
    public List<SecurityGroup> findByVirtualNetworkId(String virtualNetworkId) {
        return store.values().stream()
                .filter(sg -> virtualNetworkId.equals(sg.virtualNetworkId()))
                .collect(Collectors.toList());
    }
}
