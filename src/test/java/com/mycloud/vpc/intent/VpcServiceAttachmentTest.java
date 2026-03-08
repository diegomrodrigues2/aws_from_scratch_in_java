package com.mycloud.vpc.intent;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Attachment lifecycle in VpcService.
 *
 * <p>Requirements: 3.1–3.9
 */
class VpcServiceAttachmentTest {

    private VpcService service;
    private AttachmentRepository attachmentRepo;

    @BeforeEach
    void setUp() {
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        SubnetRepository subnetRepo = new InMemorySubnetRepository();
        attachmentRepo = new InMemoryAttachmentRepository();
        RouteDomainRepository routeDomainRepo = new InMemoryRouteDomainRepository();
        SecurityGroupRepository sgRepo = new InMemorySecurityGroupRepository();
        NetworkAclRepository naclRepo = new InMemoryNetworkAclRepository();
        LockManager lockManager = new LockManager(new InMemoryLockRepository());

        service = new VpcService(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                lockManager);
    }

    /** Creates a VirtualNetwork with CIDR "10.0.0.0/16" for use in tests. */
    private VirtualNetwork createTestVn() {
        return service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
    }

    /** Creates a /24 subnet inside the given VN. */
    private Subnet createTestSubnet(String vnId) {
        return service.createSubnet(vnId, "10.0.1.0/24", "us-east-1a");
    }

    // -------------------------------------------------------------------------
    // Create — success cases
    // -------------------------------------------------------------------------

    @Test
    void createAttachment_success() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());

        Attachment attachment = service.createAttachment(subnet.subnetId(), null, true);

        assertNotNull(attachment.attachmentId(), "attachmentId must be non-null");
        assertEquals(subnet.subnetId(), attachment.subnetId(),
                "Attachment must reference the correct subnet");
        assertEquals(vn.virtualNetworkId(), attachment.virtualNetworkId(),
                "Attachment must reference the correct VN");
        assertEquals(subnet.availabilityZone(), attachment.availabilityZone(),
                "Attachment AZ must match subnet AZ");
        assertNotNull(attachment.privateIpAddress(), "IP address must be allocated");
        assertNotNull(attachment.macAddress(), "MAC address must be generated");
        assertTrue(attachmentRepo.findById(attachment.attachmentId()).isPresent(),
                "Attachment must be persisted in the repository");
    }

    @Test
    void createAttachment_usesDefaultSecurityGroup() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());

        // null SG list
        Attachment withNull = service.createAttachment(subnet.subnetId(), null, true);
        assertEquals(List.of(vn.defaultSecurityGroupId()), withNull.securityGroupIds(),
                "null SG list must fall back to VN default SG");

        // empty SG list
        Attachment withEmpty = service.createAttachment(subnet.subnetId(), List.of(), false);
        assertEquals(List.of(vn.defaultSecurityGroupId()), withEmpty.securityGroupIds(),
                "empty SG list must fall back to VN default SG");
    }

    @Test
    void createAttachment_allocatesUniqueIps() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());

        Attachment a1 = service.createAttachment(subnet.subnetId(), null, true);
        Attachment a2 = service.createAttachment(subnet.subnetId(), null, false);

        assertNotEquals(a1.privateIpAddress(), a2.privateIpAddress(),
                "Two attachments in the same subnet must receive different IPs");
    }

    @Test
    void createAttachment_ipExhaustion_throwsException() {
        // /29 = 8 addresses: +0 network, +1 gateway, +2 DNS, +3 reserved, +7 broadcast
        // Usable: +4, +5, +6 → 3 IPs
        VirtualNetwork vn = createTestVn();
        Subnet subnet = service.createSubnet(vn.virtualNetworkId(), "10.0.2.0/29", "us-east-1a");

        service.createAttachment(subnet.subnetId(), null, true);
        service.createAttachment(subnet.subnetId(), null, false);
        service.createAttachment(subnet.subnetId(), null, false);

        // 4th attachment must fail — no IPs left
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.createAttachment(subnet.subnetId(), null, false));

        assertTrue(ex.getMessage().toLowerCase().contains("ip") ||
                        ex.getMessage().toLowerCase().contains("address") ||
                        ex.getMessage().toLowerCase().contains("subnet"),
                "Error message should mention IP exhaustion, got: " + ex.getMessage());
    }

    @Test
    void createAttachment_subnetNotFound_throwsException() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.createAttachment("non-existent-subnet-id", null, true));

        assertTrue(ex.getMessage().contains("non-existent-subnet-id"),
                "Error message should include the unknown subnet ID, got: " + ex.getMessage());
    }

    // -------------------------------------------------------------------------
    // Delete
    // -------------------------------------------------------------------------

    @Test
    void deleteAttachment_success() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());
        Attachment attachment = service.createAttachment(subnet.subnetId(), null, true);
        String id = attachment.attachmentId();

        service.deleteAttachment(id);

        assertTrue(attachmentRepo.findById(id).isEmpty(),
                "Attachment must be removed from the repository after deletion");
    }

    @Test
    void deleteAttachment_notFound_throwsException() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.deleteAttachment("non-existent-attachment-id"));

        assertTrue(ex.getMessage().contains("non-existent-attachment-id"),
                "Error message should include the unknown attachment ID, got: " + ex.getMessage());
    }

    // -------------------------------------------------------------------------
    // Attach / Detach workload
    // -------------------------------------------------------------------------

    @Test
    void attachToWorkload_success() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());
        Attachment attachment = service.createAttachment(subnet.subnetId(), null, true);

        Attachment attached = service.attachToWorkload(attachment.attachmentId(), "workload-1");

        assertEquals("workload-1", attached.workloadId(),
                "workloadId must be set after attaching to a workload");
        // Verify persisted state
        Attachment persisted = attachmentRepo.findById(attachment.attachmentId()).orElseThrow();
        assertEquals("workload-1", persisted.workloadId());
    }

    @Test
    void attachToWorkload_alreadyAttachedToDifferentWorkload_throwsException() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());
        Attachment attachment = service.createAttachment(subnet.subnetId(), null, true);

        service.attachToWorkload(attachment.attachmentId(), "workload-1");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.attachToWorkload(attachment.attachmentId(), "workload-2"));

        assertTrue(ex.getMessage().toLowerCase().contains("workload"),
                "Error message should mention workload conflict, got: " + ex.getMessage());
    }

    @Test
    void detachFromWorkload_success() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());
        Attachment attachment = service.createAttachment(subnet.subnetId(), null, true);
        service.attachToWorkload(attachment.attachmentId(), "workload-1");

        Attachment detached = service.detachFromWorkload(attachment.attachmentId());

        assertNull(detached.workloadId(), "workloadId must be null after detach");
    }

    @Test
    void detachFromWorkload_preservesIpAndMac() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());
        Attachment attachment = service.createAttachment(subnet.subnetId(), null, true);
        String originalIp = attachment.privateIpAddress();
        String originalMac = attachment.macAddress();

        service.attachToWorkload(attachment.attachmentId(), "workload-1");
        Attachment detached = service.detachFromWorkload(attachment.attachmentId());

        assertEquals(originalIp, detached.privateIpAddress(),
                "IP address must be preserved after detach");
        assertEquals(originalMac, detached.macAddress(),
                "MAC address must be preserved after detach");
        assertNull(detached.workloadId(),
                "workloadId must be null after detach");
    }
}
