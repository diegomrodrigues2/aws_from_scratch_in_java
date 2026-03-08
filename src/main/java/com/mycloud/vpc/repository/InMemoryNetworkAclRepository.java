package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.NetworkAcl;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * InMemory implementation of {@link NetworkAclRepository} backed by a {@link ConcurrentHashMap}.
 *
 * <p>Requirements: 1.1, 2.1, 3.1, 4.1, 5.1, 6.1</p>
 */
public class InMemoryNetworkAclRepository implements NetworkAclRepository {

    private final ConcurrentHashMap<String, NetworkAcl> store = new ConcurrentHashMap<>();

    @Override
    public Optional<NetworkAcl> findById(String networkAclId) {
        return Optional.ofNullable(store.get(networkAclId));
    }

    @Override
    public void save(NetworkAcl nacl) {
        store.put(nacl.networkAclId(), nacl);
    }

    @Override
    public void delete(String networkAclId) {
        store.remove(networkAclId);
    }

    @Override
    public List<NetworkAcl> findByVirtualNetworkId(String virtualNetworkId) {
        return store.values().stream()
                .filter(nacl -> virtualNetworkId.equals(nacl.virtualNetworkId()))
                .collect(Collectors.toList());
    }
}
