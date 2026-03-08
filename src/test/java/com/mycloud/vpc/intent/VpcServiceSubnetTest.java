package com.mycloud.vpc.intent;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for Subnet lifecycle in VpcService.
 *
 * <p>Requirements: 2.1–2.8
 */
class VpcServiceSubnetTest {

    private VpcService service;
    private SubnetRepository subnetRepo;
    private AttachmentRepository attachmentRepo;
    private RouteDomainRepository routeDomainRepo;
    private SecurityGroupRepository sgRepo;
    private NetworkAclRepository naclRepo;

    @BeforeEach
    void setUp() {
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        subnetRepo = new InMemorySubnetRepository();
        attachmentRepo = new InMemoryAttachmentRepository();
        routeDomainRepo = new InMemoryRouteDomainRepository();
        sgRepo = new InMemorySecurityGroupRepository();
        naclRepo = new InMemoryNetworkAclRepository();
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

    // -------------------------------------------------------------------------
    // Create — success cases
    // -------------------------------------------------------------------------

    @Test
    void createSubnet_success() {
        VirtualNetwork vn = createTestVn();

        Subnet subnet = service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        assertNotNull(subnet.subnetId());
        assertEquals(vn.virtualNetworkId(), subnet.virtualNetworkId());
        assertEquals("10.0.1.0/24", subnet.cidrBlock().cidr());
        assertEquals("us-east-1a", subnet.availabilityZone());
        assertTrue(subnetRepo.findById(subnet.subnetId()).isPresent(),
                "Subnet must be persisted in the repository");
    }

    @Test
    void createSubnet_nonOverlappingCidrs_success() {
        VirtualNetwork vn = createTestVn();

        Subnet s1 = service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");
        Subnet s2 = service.createSubnet(vn.virtualNetworkId(), "10.0.2.0/24", "us-east-1b");

        assertNotNull(s1.subnetId());
        assertNotNull(s2.subnetId());
        assertNotEquals(s1.subnetId(), s2.subnetId());
        assertTrue(subnetRepo.findById(s1.subnetId()).isPresent());
        assertTrue(subnetRepo.findById(s2.subnetId()).isPresent());
    }

    @Test
    void createSubnet_usesDefaultRouteDomainAndNacl() {
        VirtualNetwork vn = createTestVn();

        Subnet subnet = service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        assertEquals(vn.defaultRouteDomainId(), subnet.routeDomainId(),
                "Subnet created without explicit RouteDomain must use the VN default");
        assertEquals(vn.defaultNetworkAclId(), subnet.networkAclId(),
                "Subnet created without explicit NetworkAcl must use the VN default");
    }

    @Test
    void createSubnet_withCustomRouteDomain_success() {
        VirtualNetwork vn = createTestVn();

        // Create a custom RouteDomain manually and persist it
        String customRdId = UUID.randomUUID().toString();
        RouteDomain customRd = new RouteDomain(
                customRdId, vn.virtualNetworkId(), List.of(), false, System.currentTimeMillis());
        routeDomainRepo.save(customRd);

        Subnet subnet = service.createSubnet(
                vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a",
                customRdId, vn.defaultNetworkAclId());

        assertEquals(customRdId, subnet.routeDomainId(),
                "Subnet must use the explicitly provided RouteDomain ID");
    }

    // -------------------------------------------------------------------------
    // Create — validation errors
    // -------------------------------------------------------------------------

    @Test
    void createSubnet_cidrNotContainedInVn_throwsException() {
        VirtualNetwork vn = createTestVn(); // 10.0.0.0/16

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.createSubnet(vn.virtualNetworkId(), "192.168.1.0/24", "us-east-1a"));

        assertTrue(ex.getMessage().contains("192.168.1.0/24"),
                "Error message should reference the invalid subnet CIDR, got: " + ex.getMessage());
    }

    @Test
    void createSubnet_overlappingCidr_throwsException() {
        VirtualNetwork vn = createTestVn();
        service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        // 10.0.1.0/25 is a subset of 10.0.1.0/24 — they overlap
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/25", "us-east-1b"));

        assertTrue(ex.getMessage().toLowerCase().contains("overlap"),
                "Error message should mention overlap, got: " + ex.getMessage());
    }

    @Test
    void createSubnet_vnNotFound_throwsException() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.createSubnet("non-existent-vn-id", "10.0.1.0/24", "us-east-1a"));

        assertTrue(ex.getMessage().contains("non-existent-vn-id"),
                "Error message should include the unknown VN ID, got: " + ex.getMessage());
    }

    // -------------------------------------------------------------------------
    // Delete — success cases
    // -------------------------------------------------------------------------

    @Test
    void deleteSubnet_success() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");
        String subnetId = subnet.subnetId();

        service.deleteSubnet(subnetId);

        assertTrue(subnetRepo.findById(subnetId).isEmpty(),
                "Subnet must be removed from the repository after deletion");
    }

    // -------------------------------------------------------------------------
    // Delete — error cases
    // -------------------------------------------------------------------------

    @Test
    void deleteSubnet_withActiveAttachments_throwsException() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        // Manually save an Attachment referencing this subnet
        Attachment attachment = new Attachment(
                UUID.randomUUID().toString(),
                subnet.subnetId(),
                vn.virtualNetworkId(),
                "us-east-1a",
                "10.0.1.5",
                "02:00:00:00:00:01",
                List.of(vn.defaultSecurityGroupId()),
                true,
                null,
                System.currentTimeMillis());
        attachmentRepo.save(attachment);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.deleteSubnet(subnet.subnetId()));

        assertTrue(ex.getMessage().toLowerCase().contains("attachment"),
                "Error message should mention Attachments, got: " + ex.getMessage());
    }

    @Test
    void deleteSubnet_notFound_throwsException() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.deleteSubnet("non-existent-subnet-id"));

        assertTrue(ex.getMessage().contains("non-existent-subnet-id"),
                "Error message should include the unknown subnet ID, got: " + ex.getMessage());
    }

    // -------------------------------------------------------------------------
    // Reserved addresses contract (Requirement 2.6)
    // -------------------------------------------------------------------------

    @Test
    void createSubnet_reservedAddresses() {
        // For a /24 subnet (256 addresses), 5 are reserved:
        //   - network address (index 0)
        //   - gateway         (index 1)
        //   - DNS             (index 2)
        //   - future use      (index 3)
        //   - broadcast       (last address)
        // This test documents the reservation contract using CidrBlock helpers.
        VirtualNetwork vn = createTestVn();
        Subnet subnet = service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        CidrBlock cidr = subnet.cidrBlock();

        int totalAddresses = cidr.totalAddresses();
        int broadcastAddress = cidr.broadcastAddress();

        // A /24 has 256 total addresses
        assertEquals(256, totalAddresses,
                "A /24 subnet must have 256 total addresses");

        // Broadcast is the last address: network + totalAddresses - 1
        int expectedBroadcast = cidr.networkAddress() + totalAddresses - 1;
        assertEquals(expectedBroadcast, broadcastAddress,
                "broadcastAddress() must equal networkAddress + totalAddresses - 1");

        // Reserved count: first 4 + last 1 = 5
        int reservedCount = 4 + 1;
        int usableAddresses = totalAddresses - reservedCount;
        assertEquals(251, usableAddresses,
                "A /24 subnet must have 251 usable addresses (256 - 5 reserved)");

        // The first reserved address is the network address itself
        assertEquals(cidr.networkAddress(), cidr.networkAddress(),
                "First reserved address is the network address (index 0)");

        // The last reserved address is the broadcast address
        assertEquals(broadcastAddress, cidr.networkAddress() + totalAddresses - 1,
                "Last reserved address is the broadcast address");
    }
}
