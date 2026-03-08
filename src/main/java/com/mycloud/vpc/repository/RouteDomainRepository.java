package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.RouteDomain;

import java.util.List;
import java.util.Optional;

/**
 * Repository interface for {@link RouteDomain} persistence.
 * Provides CRUD operations and domain-specific queries.
 *
 * <p>Requirements: 1.1, 1.8</p>
 */
public interface RouteDomainRepository {

    /**
     * Finds a RouteDomain by its unique identifier.
     *
     * @param routeDomainId the unique identifier of the RouteDomain
     * @return an Optional containing the RouteDomain if found, empty otherwise
     */
    Optional<RouteDomain> findById(String routeDomainId);

    /**
     * Persists a RouteDomain, creating or updating as needed.
     *
     * @param routeDomain the RouteDomain to save
     */
    void save(RouteDomain routeDomain);

    /**
     * Removes a RouteDomain by its unique identifier.
     *
     * @param routeDomainId the unique identifier of the RouteDomain to delete
     */
    void delete(String routeDomainId);

    /**
     * Returns all RouteDomains belonging to the given VirtualNetwork.
     * Used to check for custom RouteDomains before deleting a VirtualNetwork.
     *
     * @param virtualNetworkId the VirtualNetwork identifier
     * @return list of RouteDomains in the VirtualNetwork, empty list if none
     */
    List<RouteDomain> findByVirtualNetworkId(String virtualNetworkId);
}
