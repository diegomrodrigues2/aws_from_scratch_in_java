package com.mycloud.core.repository;

import com.mycloud.core.identity.ServicePrincipal;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of {@link ServicePrincipalRepository}.
 * Thread-safe via {@link ConcurrentHashMap}.
 */
public final class InMemoryServicePrincipalRepository implements ServicePrincipalRepository {

    private final ConcurrentHashMap<String, ServicePrincipal> principals = new ConcurrentHashMap<>();

    @Override
    public Optional<ServicePrincipal> findByClientId(String clientId) {
        return Optional.ofNullable(principals.get(clientId));
    }

    @Override
    public void save(ServicePrincipal servicePrincipal) {
        principals.put(servicePrincipal.getClientId(), servicePrincipal);
    }

    @Override
    public void delete(String clientId) {
        principals.remove(clientId);
    }
}
