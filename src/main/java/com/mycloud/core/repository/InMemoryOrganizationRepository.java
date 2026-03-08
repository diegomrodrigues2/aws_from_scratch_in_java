package com.mycloud.core.repository;

import com.mycloud.core.identity.Organization;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of {@link OrganizationRepository}.
 * Thread-safe via {@link ConcurrentHashMap}.
 */
public final class InMemoryOrganizationRepository implements OrganizationRepository {

    private final ConcurrentHashMap<String, Organization> organizations = new ConcurrentHashMap<>();

    @Override
    public Optional<Organization> findById(String orgId) {
        return Optional.ofNullable(organizations.get(orgId));
    }

    @Override
    public void save(Organization organization) {
        organizations.put(organization.getId(), organization);
    }

    @Override
    public void delete(String orgId) {
        organizations.remove(orgId);
    }
}
