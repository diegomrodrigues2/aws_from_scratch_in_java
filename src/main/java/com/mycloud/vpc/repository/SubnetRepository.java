package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.Subnet;

import java.util.List;
import java.util.Optional;

/**
 * Repository interface for {@link Subnet} persistence.
 * Provides CRUD operations and domain-specific queries.
 *
 * <p>Requirements: 1.1, 2.7</p>
 */
public interface SubnetRepository {

    /**
     * Finds a Subnet by its unique identifier.
     *
     * @param subnetId the unique identifier of the Subnet
     * @return an Optional containing the Subnet if found, empty otherwise
     */
    Optional<Subnet> findById(String subnetId);

    /**
     * Persists a Subnet, creating or updating as needed.
     *
     * @param subnet the Subnet to save
     */
    void save(Subnet subnet);

    /**
     * Removes a Subnet by its unique identifier.
     *
     * @param subnetId the unique identifier of the Subnet to delete
     */
    void delete(String subnetId);

    /**
     * Returns all Subnets belonging to the given VirtualNetwork.
     *
     * @param virtualNetworkId the VirtualNetwork identifier
     * @return list of Subnets in the VirtualNetwork, empty list if none
     */
    List<Subnet> findByVirtualNetworkId(String virtualNetworkId);

    /**
     * Returns all Subnets associated with the given RouteDomain.
     * Used to determine the scope of recompilation when a RouteDomain changes.
     *
     * @param routeDomainId the RouteDomain identifier
     * @return list of Subnets using this RouteDomain, empty list if none
     */
    List<Subnet> findByRouteDomainId(String routeDomainId);

    /**
     * Returns all Subnets associated with the given NetworkAcl.
     * Used to determine the scope of recompilation when a NetworkAcl changes.
     *
     * @param networkAclId the NetworkAcl identifier
     * @return list of Subnets using this NetworkAcl, empty list if none
     */
    List<Subnet> findByNetworkAclId(String networkAclId);
}
