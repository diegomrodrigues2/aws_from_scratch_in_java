package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.VirtualNetwork;

import java.util.List;
import java.util.Optional;

/**
 * Repository interface for {@link VirtualNetwork} persistence.
 * Provides CRUD operations and domain-specific queries.
 *
 * <p>Requirements: 1.1, 1.8</p>
 */
public interface VirtualNetworkRepository {

    /**
     * Finds a VirtualNetwork by its unique identifier.
     *
     * @param virtualNetworkId the unique identifier of the VirtualNetwork
     * @return an Optional containing the VirtualNetwork if found, empty otherwise
     */
    Optional<VirtualNetwork> findById(String virtualNetworkId);

    /**
     * Persists a VirtualNetwork, creating or updating as needed.
     *
     * @param vn the VirtualNetwork to save
     */
    void save(VirtualNetwork vn);

    /**
     * Removes a VirtualNetwork by its unique identifier.
     *
     * @param virtualNetworkId the unique identifier of the VirtualNetwork to delete
     */
    void delete(String virtualNetworkId);

    /**
     * Returns all VirtualNetworks belonging to the given account.
     *
     * @param accountId the account identifier
     * @return list of VirtualNetworks owned by the account, empty list if none
     */
    List<VirtualNetwork> findByAccountId(String accountId);

    /**
     * Checks whether a VirtualNetwork with the given VNI already exists.
     * Used to enforce VNI uniqueness during allocation.
     *
     * @param vni the VXLAN Network Identifier to check
     * @return true if a VirtualNetwork with this VNI exists, false otherwise
     */
    boolean existsByVni(int vni);

    /**
     * Finds a VirtualNetwork by its VXLAN Network Identifier.
     *
     * @param vni the VXLAN Network Identifier
     * @return an Optional containing the VirtualNetwork if found, empty otherwise
     */
    Optional<VirtualNetwork> findByVni(int vni);
}
