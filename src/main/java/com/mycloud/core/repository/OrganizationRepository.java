package com.mycloud.core.repository;

import com.mycloud.core.identity.Organization;

import java.util.Optional;

/**
 * Persistence contract for {@link Organization} entities.
 * Implementations may be backed by an in-memory store or a database.
 */
public interface OrganizationRepository {

    /** Returns the organization with the given ID, or empty if not found. */
    Optional<Organization> findById(String orgId);

    /** Persists an organization. */
    void save(Organization organization);

    /** Removes the organization with the given ID. */
    void delete(String orgId);
}
