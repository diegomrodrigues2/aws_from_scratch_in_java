package com.mycloud.vpc.integration;

import com.mycloud.compute.network.ENI;
import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.intent.VpcService;
import com.mycloud.vpc.repository.AttachmentRepository;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Adapter (GoF) that implements {@link NetworkProvider} by delegating to {@link VpcService}.
 *
 * <p>Translates between the VPC domain model and the compute model:
 * {@link Attachment} → {@link ENI}
 *
 * <p>Requirements: 10.1, 10.2, 10.3, 10.4
 */
public class VpcNetworkProvider implements NetworkProvider {

    private final VpcService vpcService;
    private final AttachmentRepository attachmentRepository;

    public VpcNetworkProvider(
            VpcService vpcService,
            AttachmentRepository attachmentRepository) {
        this.vpcService = Objects.requireNonNull(vpcService, "vpcService must not be null");
        this.attachmentRepository = Objects.requireNonNull(attachmentRepository, "attachmentRepository must not be null");
    }

    /**
     * Creates a primary or non-primary Attachment and translates it to an ENI.
     * Requirements: 10.1, 10.2
     */
    @Override
    public ENI createAttachment(String subnetId, List<String> securityGroupIds, boolean isPrimary) {
        Attachment attachment = vpcService.createAttachment(subnetId, securityGroupIds, isPrimary);
        return toENI(attachment);
    }

    /**
     * Creates a secondary Attachment for a workload and returns it as an ENI.
     * Requirements: 10.1, 10.2
     */
    @Override
    public ENI createSecondaryAttachment(String subnetId, String workloadId) {
        Attachment attachment = vpcService.createAttachment(subnetId, Collections.emptyList(), false);
        Attachment attached = vpcService.attachToWorkload(attachment.attachmentId(), workloadId);
        return toENI(attached);
    }

    /**
     * Releases (deletes) the Attachment.
     * Requirements: 10.3
     */
    @Override
    public void releaseAttachment(String attachmentId) {
        vpcService.deleteAttachment(attachmentId);
    }

    /**
     * Attaches an existing Attachment to a workload and returns the updated ENI.
     * Requirements: 10.1, 10.4
     */
    @Override
    public ENI attachToWorkload(String attachmentId, String workloadId) {
        Attachment attachment = vpcService.attachToWorkload(attachmentId, workloadId);
        return toENI(attachment);
    }

    /**
     * Detaches an Attachment from its workload, preserving IP and MAC identity.
     * Requirements: 10.3
     */
    @Override
    public void detachFromWorkload(String attachmentId) {
        vpcService.detachFromWorkload(attachmentId);
    }

    /**
     * Releases all Attachments associated with the given workload.
     * Requirements: 10.3
     */
    @Override
    public void releaseWorkloadAttachments(String workloadId) {
        List<Attachment> attachments = attachmentRepository.findByWorkloadId(workloadId);
        for (Attachment attachment : attachments) {
            vpcService.deleteAttachment(attachment.attachmentId());
        }
    }

    // ── Translation helpers (Adapter pattern) ────────────────────────────────

    /**
     * Translates a VPC {@link Attachment} to a compute {@link ENI}.
     */
    private ENI toENI(Attachment attachment) {
        return new ENI(
                attachment.attachmentId(),
                attachment.workloadId(),
                attachment.subnetId(),
                attachment.virtualNetworkId(),
                attachment.availabilityZone(),
                attachment.privateIpAddress(),
                null,   // publicIpAddress — not managed by VPC module
                attachment.macAddress(),
                Collections.unmodifiableList(attachment.securityGroupIds()),
                attachment.isPrimary(),
                attachment.createdAt()
        );
    }

}
