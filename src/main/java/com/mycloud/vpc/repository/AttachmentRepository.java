package com.mycloud.vpc.repository;

import com.mycloud.vpc.intent.Attachment;

import java.util.List;
import java.util.Optional;

/**
 * Repository interface for {@link Attachment} persistence.
 * Provides CRUD operations and domain-specific queries including IP uniqueness checks.
 *
 * <p>Requirements: 1.1, 3.3</p>
 */
public interface AttachmentRepository {

    /**
     * Finds an Attachment by its unique identifier.
     *
     * @param attachmentId the unique identifier of the Attachment
     * @return an Optional containing the Attachment if found, empty otherwise
     */
    Optional<Attachment> findById(String attachmentId);

    /**
     * Persists an Attachment, creating or updating as needed.
     *
     * @param attachment the Attachment to save
     */
    void save(Attachment attachment);

    /**
     * Removes an Attachment by its unique identifier.
     *
     * @param attachmentId the unique identifier of the Attachment to delete
     */
    void delete(String attachmentId);

    /**
     * Returns all Attachments within the given Subnet.
     * Used to check for active Attachments before deleting a Subnet.
     *
     * @param subnetId the Subnet identifier
     * @return list of Attachments in the Subnet, empty list if none
     */
    List<Attachment> findBySubnetId(String subnetId);

    /**
     * Returns all Attachments belonging to the given VirtualNetwork.
     * Used to check for active Attachments before deleting a VirtualNetwork.
     *
     * @param virtualNetworkId the VirtualNetwork identifier
     * @return list of Attachments in the VirtualNetwork, empty list if none
     */
    List<Attachment> findByVirtualNetworkId(String virtualNetworkId);

    /**
     * Returns all Attachments that reference the given SecurityGroup.
     * Used to determine the scope of recompilation when a SecurityGroup changes.
     *
     * @param securityGroupId the SecurityGroup identifier
     * @return list of Attachments using this SecurityGroup, empty list if none
     */
    List<Attachment> findBySecurityGroupId(String securityGroupId);

    /**
     * Returns all Attachments currently associated with the given workload.
     * Used to release all network interfaces when a workload is terminated.
     *
     * @param workloadId the workload identifier
     * @return list of Attachments attached to the workload, empty list if none
     */
    List<Attachment> findByWorkloadId(String workloadId);

    /**
     * Checks whether an IP address is already allocated within the given Subnet.
     * Enforces IP uniqueness during Attachment creation.
     *
     * @param subnetId   the Subnet identifier
     * @param ipAddress  the IP address to check
     * @return true if the IP is already in use within the Subnet, false otherwise
     */
    boolean existsByIpInSubnet(String subnetId, String ipAddress);
}
