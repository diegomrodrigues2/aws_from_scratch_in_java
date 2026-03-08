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
 * Unit tests for VirtualNetwork lifecycle in VpcService.
 *
 * <p>Requirements: 1.1–1.9
 */
class VpcServiceVirtualNetworkTest {

    private VpcService service;
    private VirtualNetworkRepository vnRepo;
    private SubnetRepository subnetRepo;
    private AttachmentRepository attachmentRepo;
    private RouteDomainRepository routeDomainRepo;
    private SecurityGroupRepository sgRepo;
    private NetworkAclRepository naclRepo;

    @BeforeEach
    void setUp() {
        vnRepo = new InMemoryVirtualNetworkRepository();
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

    // --- Create ---

    @Test
    void createVirtualNetwork_success() {
        VirtualNetwork vn = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");

        assertNotNull(vn.virtualNetworkId());
        assertEquals("acct-1", vn.accountId());
        assertEquals("10.0.0.0/16", vn.cidrBlock().cidr());
        assertTrue(vn.vni() >= 1 && vn.vni() <= 16_777_215);

        // VN is persisted
        assertTrue(vnRepo.findById(vn.virtualNetworkId()).isPresent());

        // Default RouteDomain is created
        assertNotNull(vn.defaultRouteDomainId());
        assertTrue(routeDomainRepo.findById(vn.defaultRouteDomainId()).isPresent());

        // Default SecurityGroup is created
        assertNotNull(vn.defaultSecurityGroupId());
        assertTrue(sgRepo.findById(vn.defaultSecurityGroupId()).isPresent());

        // Default NetworkAcl is created
        assertNotNull(vn.defaultNetworkAclId());
        assertTrue(naclRepo.findById(vn.defaultNetworkAclId()).isPresent());
    }

    @Test
    void createVirtualNetwork_invalidCidr_throwsException() {
        // 8.8.8.0/24 is not RFC 1918
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.createVirtualNetwork("acct-1", "8.8.8.0/24", "us-east-1"));

        assertTrue(ex.getMessage().contains("RFC 1918"),
                "Error message should mention RFC 1918, got: " + ex.getMessage());
    }

    @Test
    void createVirtualNetwork_invalidPrefixLength_throwsException() {
        // /8 is outside the allowed /16–/28 range
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.createVirtualNetwork("acct-1", "10.0.0.0/8", "us-east-1"));

        assertTrue(ex.getMessage().contains("prefix"),
                "Error message should mention prefix length, got: " + ex.getMessage());
    }

    @Test
    void createVirtualNetwork_vniUniqueness() {
        VirtualNetwork vn1 = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        VirtualNetwork vn2 = service.createVirtualNetwork("acct-2", "172.16.0.0/16", "us-east-1");

        assertNotEquals(vn1.vni(), vn2.vni(),
                "Two distinct VirtualNetworks must have different VNIs");
    }

    @Test
    void createVirtualNetwork_defaultRouteDomainHasLocalRoute() {
        VirtualNetwork vn = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");

        RouteDomain rd = routeDomainRepo.findById(vn.defaultRouteDomainId()).orElseThrow();
        List<RouteEntry> routes = rd.routes();

        assertEquals(1, routes.size(), "Default RouteDomain should have exactly one route");

        RouteEntry localRoute = routes.get(0);
        assertEquals(NextHopType.LOCAL, localRoute.nextHop().type(),
                "The single default route must be of type LOCAL");
        assertEquals("10.0.0.0/16", localRoute.destinationCidr().cidr(),
                "The LOCAL route destination must match the VN CIDR");
    }

    @Test
    void createVirtualNetwork_defaultNetworkAclAllowsAll() {
        VirtualNetwork vn = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");

        NetworkAcl nacl = naclRepo.findById(vn.defaultNetworkAclId()).orElseThrow();

        // The first ingress rule (lowest ruleNumber) must be ALLOW
        NetworkAclRule firstIngress = nacl.ingressRules().stream()
                .min(java.util.Comparator.comparingInt(NetworkAclRule::ruleNumber))
                .orElseThrow(() -> new AssertionError("No ingress rules found"));
        assertEquals(RuleAction.ALLOW, firstIngress.action(),
                "Default NACL first ingress rule must be ALLOW");

        // The first egress rule (lowest ruleNumber) must be ALLOW
        NetworkAclRule firstEgress = nacl.egressRules().stream()
                .min(java.util.Comparator.comparingInt(NetworkAclRule::ruleNumber))
                .orElseThrow(() -> new AssertionError("No egress rules found"));
        assertEquals(RuleAction.ALLOW, firstEgress.action(),
                "Default NACL first egress rule must be ALLOW");
    }

    // --- Delete ---

    @Test
    void deleteVirtualNetwork_success() {
        VirtualNetwork vn = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        String vnId = vn.virtualNetworkId();

        service.deleteVirtualNetwork(vnId);

        assertTrue(vnRepo.findById(vnId).isEmpty(),
                "VirtualNetwork should be removed after deletion");
    }

    @Test
    void deleteVirtualNetwork_withSubnets_throwsException() {
        VirtualNetwork vn = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.deleteVirtualNetwork(vn.virtualNetworkId()));

        assertTrue(ex.getMessage().toLowerCase().contains("subnet"),
                "Error message should mention Subnets, got: " + ex.getMessage());
    }

    @Test
    void deleteVirtualNetwork_withAttachments_throwsException() {
        VirtualNetwork vn = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        Subnet subnet = service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        // Manually save an Attachment since createAttachment is not yet implemented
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

        // Must fail because of the Subnet (checked first), but we also verify Attachment check
        // by removing the subnet first and keeping only the attachment
        subnetRepo.delete(subnet.subnetId());

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.deleteVirtualNetwork(vn.virtualNetworkId()));

        assertTrue(ex.getMessage().toLowerCase().contains("attachment"),
                "Error message should mention Attachments, got: " + ex.getMessage());
    }

    @Test
    void deleteVirtualNetwork_notFound_throwsException() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.deleteVirtualNetwork("non-existent-id"));

        assertTrue(ex.getMessage().contains("non-existent-id"),
                "Error message should include the unknown ID, got: " + ex.getMessage());
    }
}
