package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.NetworkAcl;

import java.util.List;
import java.util.Optional;

/**
 * Repository interface for {@link NetworkAcl} persistence.
 * Provides CRUD operations and domain-specific queries.
 *
 * <p>Requirements: 1.1, 1.8</p>
 */
public interface NetworkAclRepository {

    /**
     * Finds a NetworkAcl by its unique identifier.
     *
     * @param networkAclId the unique identifier of the NetworkAcl
     * @return an Optional containing the NetworkAcl if found, empty otherwise
     */
    Optional<NetworkAcl> findById(String networkAclId);

    /**
     * Persists a NetworkAcl, creating or updating as needed.
     *
     * @param nacl the NetworkAcl to save
     */
    void save(NetworkAcl nacl);

    /**
     * Removes a NetworkAcl by its unique identifier.
     *
     * @param networkAclId the unique identifier of the NetworkAcl to delete
     */
    void delete(String networkAclId);

    /**
     * Returns all NetworkAcls belonging to the given VirtualNetwork.
     * Used to check for custom NetworkAcls before deleting a VirtualNetwork.
     *
     * @param virtualNetworkId the VirtualNetwork identifier
     * @return list of NetworkAcls in the VirtualNetwork, empty list if none
     */
    List<NetworkAcl> findByVirtualNetworkId(String virtualNetworkId);
}
