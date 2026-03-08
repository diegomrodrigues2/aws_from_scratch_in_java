package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.SecurityGroup;

import java.util.List;
import java.util.Optional;

/**
 * Repository interface for {@link SecurityGroup} persistence.
 * Provides CRUD operations and domain-specific queries.
 *
 * <p>Requirements: 1.1, 1.8</p>
 */
public interface SecurityGroupRepository {

    /**
     * Finds a SecurityGroup by its unique identifier.
     *
     * @param securityGroupId the unique identifier of the SecurityGroup
     * @return an Optional containing the SecurityGroup if found, empty otherwise
     */
    Optional<SecurityGroup> findById(String securityGroupId);

    /**
     * Persists a SecurityGroup, creating or updating as needed.
     *
     * @param sg the SecurityGroup to save
     */
    void save(SecurityGroup sg);

    /**
     * Removes a SecurityGroup by its unique identifier.
     *
     * @param securityGroupId the unique identifier of the SecurityGroup to delete
     */
    void delete(String securityGroupId);

    /**
     * Returns all SecurityGroups belonging to the given VirtualNetwork.
     * Used to check for custom SecurityGroups before deleting a VirtualNetwork.
     *
     * @param virtualNetworkId the VirtualNetwork identifier
     * @return list of SecurityGroups in the VirtualNetwork, empty list if none
     */
    List<SecurityGroup> findByVirtualNetworkId(String virtualNetworkId);
}
