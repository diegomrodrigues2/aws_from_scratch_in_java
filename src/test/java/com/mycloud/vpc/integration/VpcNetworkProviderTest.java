package com.mycloud.vpc.integration;

import com.mycloud.compute.network.ENI;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.vpc.intent.Subnet;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.intent.VpcService;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link VpcNetworkProvider} adapter.
 *
 * <p>Uses InMemory repositories and a real {@link VpcService} — no mocks.
 *
 * <p>Requirements: 10.1–10.6
 */
class VpcNetworkProviderTest {

    private VpcService vpcService;
    private AttachmentRepository attachmentRepository;
    private VpcNetworkProvider networkProvider;

    @BeforeEach
    void setUp() {
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        SubnetRepository subnetRepo = new InMemorySubnetRepository();
        attachmentRepository = new InMemoryAttachmentRepository();
        RouteDomainRepository routeDomainRepo = new InMemoryRouteDomainRepository();
        SecurityGroupRepository sgRepo = new InMemorySecurityGroupRepository();
        NetworkAclRepository naclRepo = new InMemoryNetworkAclRepository();
        LockManager lockManager = new LockManager(new InMemoryLockRepository());

        vpcService = new VpcService(
                vnRepo, subnetRepo, attachmentRepository,
                routeDomainRepo, sgRepo, naclRepo,
                lockManager);

        networkProvider = new VpcNetworkProvider(vpcService, attachmentRepository);
    }

    /** Creates a VirtualNetwork and a /24 Subnet for use in tests. */
    private Subnet createVnAndSubnet() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        return vpcService.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");
    }

    // -------------------------------------------------------------------------
    // createAttachment — primary ENI
    // -------------------------------------------------------------------------

    @Test
    void createAttachment_returnsPrimaryEni() {
        Subnet subnet = createVnAndSubnet();

        ENI eni = networkProvider.createAttachment(subnet.subnetId(), null, true);

        assertEquals(subnet.subnetId(), eni.subnetId(), "ENI subnetId must match");
        assertEquals(subnet.virtualNetworkId(), eni.vpcId(), "ENI vpcId must match VN id");
        assertNotNull(eni.privateIpAddress(), "ENI must have an allocated IP");
        assertNotNull(eni.macAddress(), "ENI must have a generated MAC");
        assertTrue(eni.isPrimary(), "ENI must be primary");
    }

    // -------------------------------------------------------------------------
    // createSecondaryAttachment
    // -------------------------------------------------------------------------

    @Test
    void createSecondaryAttachment_returnsEniAttachedToWorkload() {
        Subnet subnet = createVnAndSubnet();

        ENI eni = networkProvider.createSecondaryAttachment(subnet.subnetId(), "workload-1");

        assertEquals("workload-1", eni.instanceId(), "ENI instanceId must be the workload id");
        assertFalse(eni.isPrimary(), "Secondary ENI must not be primary");
    }

    // -------------------------------------------------------------------------
    // releaseAttachment
    // -------------------------------------------------------------------------

    @Test
    void releaseAttachment_removesFromRepository() {
        Subnet subnet = createVnAndSubnet();
        ENI eni = networkProvider.createAttachment(subnet.subnetId(), null, true);
        String attachmentId = eni.eniId();

        assertTrue(attachmentRepository.findById(attachmentId).isPresent(),
                "Attachment must exist before release");

        networkProvider.releaseAttachment(attachmentId);

        assertTrue(attachmentRepository.findById(attachmentId).isEmpty(),
                "Attachment must be removed from repository after release");
    }

    // -------------------------------------------------------------------------
    // attachToWorkload
    // -------------------------------------------------------------------------

    @Test
    void attachToWorkload_updatesWorkloadId() {
        Subnet subnet = createVnAndSubnet();
        ENI eni = networkProvider.createAttachment(subnet.subnetId(), null, true);

        ENI updated = networkProvider.attachToWorkload(eni.eniId(), "workload-1");

        assertEquals("workload-1", updated.instanceId(),
                "ENI instanceId must reflect the attached workload");
    }

    // -------------------------------------------------------------------------
    // detachFromWorkload
    // -------------------------------------------------------------------------

    @Test
    void detachFromWorkload_clearsWorkloadId() {
        Subnet subnet = createVnAndSubnet();
        ENI eni = networkProvider.createAttachment(subnet.subnetId(), null, true);
        networkProvider.attachToWorkload(eni.eniId(), "workload-1");

        networkProvider.detachFromWorkload(eni.eniId());

        assertNull(
                attachmentRepository.findById(eni.eniId()).orElseThrow().workloadId(),
                "workloadId must be null in repository after detach");
    }

    // -------------------------------------------------------------------------
    // releaseWorkloadAttachments
    // -------------------------------------------------------------------------

    @Test
    void releaseWorkloadAttachments_removesAllForWorkload() {
        Subnet subnet = createVnAndSubnet();
        ENI eni1 = networkProvider.createAttachment(subnet.subnetId(), null, true);
        ENI eni2 = networkProvider.createAttachment(subnet.subnetId(), null, false);

        networkProvider.attachToWorkload(eni1.eniId(), "workload-1");
        networkProvider.attachToWorkload(eni2.eniId(), "workload-1");

        networkProvider.releaseWorkloadAttachments("workload-1");

        assertTrue(attachmentRepository.findById(eni1.eniId()).isEmpty(),
                "First attachment must be removed");
        assertTrue(attachmentRepository.findById(eni2.eniId()).isEmpty(),
                "Second attachment must be removed");
    }

    // -------------------------------------------------------------------------
    // Model translation — Attachment → ENI field mapping
    // -------------------------------------------------------------------------

    @Test
    void modelTranslation_attachmentToEni() {
        Subnet subnet = createVnAndSubnet();
        ENI eni = networkProvider.createAttachment(subnet.subnetId(), null, true);

        // Retrieve the underlying Attachment to compare fields
        var attachment = attachmentRepository.findById(eni.eniId()).orElseThrow();

        assertEquals(attachment.attachmentId(), eni.eniId(), "attachmentId → eniId");
        assertEquals(attachment.virtualNetworkId(), eni.vpcId(), "virtualNetworkId → vpcId");
        assertEquals(attachment.subnetId(), eni.subnetId(), "subnetId → subnetId");
        assertEquals(attachment.privateIpAddress(), eni.privateIpAddress(), "privateIpAddress → privateIpAddress");
        assertEquals(attachment.macAddress(), eni.macAddress(), "macAddress → macAddress");
        assertEquals(attachment.securityGroupIds(), eni.securityGroupIds(), "securityGroupIds → securityGroupIds");
    }
}
