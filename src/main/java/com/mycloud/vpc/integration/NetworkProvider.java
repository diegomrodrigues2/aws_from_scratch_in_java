package com.mycloud.vpc.integration;

import com.mycloud.compute.network.ENI;

import java.util.List;

/**
 * Adapter interface (GoF) that exposes VPC network operations to the compute module.
 *
 * <p>The compute module uses this interface to manage network interfaces without
 * coupling to the VPC domain model internals. Implementations translate between
 * {@link com.mycloud.vpc.intent.Attachment} and {@link ENI}, and between
 * {@link com.mycloud.vpc.intent.VirtualNetwork}/{@link com.mycloud.vpc.intent.Subnet}
 * and their compute counterparts.
 *
 * <p>Requirements: 10.1, 10.2, 10.3, 10.4
 */
public interface NetworkProvider {

    /**
     * Creates a primary Attachment in the given subnet and returns it as an ENI.
     *
     * @param subnetId         the subnet in which to create the attachment
     * @param securityGroupIds security groups to associate; empty list uses the default SG
     * @param isPrimary        whether this is the primary network interface
     * @return the created ENI with allocated IP, MAC and security group associations
     */
    ENI createAttachment(String subnetId, List<String> securityGroupIds, boolean isPrimary);

    /**
     * Creates a secondary Attachment for a workload in the given subnet.
     *
     * @param subnetId   the subnet in which to create the attachment
     * @param workloadId the workload that will own this secondary interface
     * @return the created ENI attached to the workload
     */
    ENI createSecondaryAttachment(String subnetId, String workloadId);

    /**
     * Releases (deletes) the Attachment identified by {@code attachmentId}.
     *
     * @param attachmentId the attachment to release
     */
    void releaseAttachment(String attachmentId);

    /**
     * Attaches an existing Attachment to a workload and returns the updated ENI.
     *
     * @param attachmentId the attachment to associate
     * @param workloadId   the workload to attach to
     * @return the updated ENI reflecting the new workload association
     */
    ENI attachToWorkload(String attachmentId, String workloadId);

    /**
     * Detaches an Attachment from its current workload, preserving IP and MAC identity.
     *
     * @param attachmentId the attachment to detach
     */
    void detachFromWorkload(String attachmentId);

    /**
     * Releases all Attachments associated with the given workload.
     *
     * @param workloadId the workload whose attachments should be released
     */
    void releaseWorkloadAttachments(String workloadId);
}
