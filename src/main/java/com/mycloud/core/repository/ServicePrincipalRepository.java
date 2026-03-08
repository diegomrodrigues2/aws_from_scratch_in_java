package com.mycloud.core.repository;

import com.mycloud.core.identity.ServicePrincipal;

import java.util.Optional;

/**
 * Persistence contract for {@link ServicePrincipal} identities.
 * Implementations may be backed by an in-memory store or a database.
 */
public interface ServicePrincipalRepository {

    /** Returns the service principal with the given client ID, or empty if not found. */
    Optional<ServicePrincipal> findByClientId(String clientId);

    /** Persists a service principal. */
    void save(ServicePrincipal servicePrincipal);

    /** Removes the service principal with the given client ID. */
    void delete(String clientId);
}
