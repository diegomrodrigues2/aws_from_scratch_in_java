package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.VirtualNetwork;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * InMemory implementation of {@link VirtualNetworkRepository} backed by a {@link ConcurrentHashMap}.
 *
 * <p>Requirements: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1</p>
 */
public class InMemoryVirtualNetworkRepository implements VirtualNetworkRepository {

    private final ConcurrentHashMap<String, VirtualNetwork> store = new ConcurrentHashMap<>();

    @Override
    public Optional<VirtualNetwork> findById(String virtualNetworkId) {
        return Optional.ofNullable(store.get(virtualNetworkId));
    }

    @Override
    public void save(VirtualNetwork vn) {
        store.put(vn.virtualNetworkId(), vn);
    }

    @Override
    public void delete(String virtualNetworkId) {
        store.remove(virtualNetworkId);
    }

    @Override
    public List<VirtualNetwork> findByAccountId(String accountId) {
        return store.values().stream()
                .filter(vn -> accountId.equals(vn.accountId()))
                .collect(Collectors.toList());
    }

    @Override
    public boolean existsByVni(int vni) {
        return store.values().stream().anyMatch(vn -> vn.vni() == vni);
    }

    @Override
    public Optional<VirtualNetwork> findByVni(int vni) {
        return store.values().stream().filter(vn -> vn.vni() == vni).findFirst();
    }
}
