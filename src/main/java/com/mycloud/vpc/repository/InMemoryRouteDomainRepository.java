package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.RouteDomain;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * InMemory implementation of {@link RouteDomainRepository} backed by a {@link ConcurrentHashMap}.
 *
 * <p>Requirements: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1</p>
 */
public class InMemoryRouteDomainRepository implements RouteDomainRepository {

    private final ConcurrentHashMap<String, RouteDomain> store = new ConcurrentHashMap<>();

    @Override
    public Optional<RouteDomain> findById(String routeDomainId) {
        return Optional.ofNullable(store.get(routeDomainId));
    }

    @Override
    public void save(RouteDomain routeDomain) {
        store.put(routeDomain.routeDomainId(), routeDomain);
    }

    @Override
    public void delete(String routeDomainId) {
        store.remove(routeDomainId);
    }

    @Override
    public List<RouteDomain> findByVirtualNetworkId(String virtualNetworkId) {
        return store.values().stream()
                .filter(rd -> virtualNetworkId.equals(rd.virtualNetworkId()))
                .collect(Collectors.toList());
    }
}
