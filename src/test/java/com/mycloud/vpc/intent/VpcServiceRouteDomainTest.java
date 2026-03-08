package com.mycloud.vpc.intent;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for RouteDomain lifecycle in VpcService.
 *
 * <p>Requirements: 4.1–4.7
 */
class VpcServiceRouteDomainTest {

    private VpcService service;
    private RouteDomainRepository routeDomainRepo;
    private SubnetRepository subnetRepo;

    @BeforeEach
    void setUp() {
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        subnetRepo = new InMemorySubnetRepository();
        AttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        routeDomainRepo = new InMemoryRouteDomainRepository();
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
    // createRouteDomain
    // -------------------------------------------------------------------------

    @Test
    void createRouteDomain_success() {
        VirtualNetwork vn = createTestVn();

        RouteDomain rd = service.createRouteDomain(vn.virtualNetworkId());

        assertNotNull(rd.routeDomainId(), "routeDomainId must be non-null");
        assertEquals(vn.virtualNetworkId(), rd.virtualNetworkId(),
                "RouteDomain must reference the correct VN");
        assertFalse(rd.isDefault(), "Custom RouteDomain must not be the default");
        assertTrue(routeDomainRepo.findById(rd.routeDomainId()).isPresent(),
                "RouteDomain must be persisted in the repository");
    }

    // -------------------------------------------------------------------------
    // addRoute
    // -------------------------------------------------------------------------

    @Test
    void addRoute_success() {
        VirtualNetwork vn = createTestVn();
        RouteDomain rd = service.createRouteDomain(vn.virtualNetworkId());

        service.addRoute(rd.routeDomainId(), "10.0.3.0/24",
                new NextHopIntent(NextHopType.GATEWAY, "igw-1"));

        RouteDomain updated = routeDomainRepo.findById(rd.routeDomainId()).orElseThrow();
        List<RouteEntry> routes = updated.routes();

        assertEquals(1, routes.size(), "RouteDomain should have exactly one route after addRoute");
        RouteEntry entry = routes.get(0);
        assertEquals("10.0.3.0/24", entry.destinationCidr().cidr());
        assertEquals(NextHopType.GATEWAY, entry.nextHop().type());
    }

    @Test
    void addRoute_replacesExistingRouteWithSamePrefix() {
        VirtualNetwork vn = createTestVn();
        RouteDomain rd = service.createRouteDomain(vn.virtualNetworkId());

        service.addRoute(rd.routeDomainId(), "10.0.3.0/24",
                new NextHopIntent(NextHopType.GATEWAY, "igw-1"));
        service.addRoute(rd.routeDomainId(), "10.0.3.0/24",
                new NextHopIntent(NextHopType.BLACKHOLE, null));

        RouteDomain updated = routeDomainRepo.findById(rd.routeDomainId()).orElseThrow();
        List<RouteEntry> routes = updated.routes();

        assertEquals(1, routes.size(),
                "Only one route should exist after replacing with same CIDR prefix");
        assertEquals(NextHopType.BLACKHOLE, routes.get(0).nextHop().type(),
                "The route should have been replaced with BLACKHOLE");
    }

    @Test
    void addRoute_localRouteProtection_throwsException() {
        VirtualNetwork vn = createTestVn();
        String defaultRdId = vn.defaultRouteDomainId();

        // The default RouteDomain already has a LOCAL route for "10.0.0.0/16"
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.addRoute(defaultRdId, "10.0.0.0/16",
                        new NextHopIntent(NextHopType.LOCAL, null)));

        assertTrue(ex.getMessage().toLowerCase().contains("local"),
                "Error message should mention LOCAL route protection, got: " + ex.getMessage());
    }

    // -------------------------------------------------------------------------
    // removeRoute
    // -------------------------------------------------------------------------

    @Test
    void removeRoute_success() {
        VirtualNetwork vn = createTestVn();
        RouteDomain rd = service.createRouteDomain(vn.virtualNetworkId());

        service.addRoute(rd.routeDomainId(), "10.0.3.0/24",
                new NextHopIntent(NextHopType.GATEWAY, "igw-1"));
        service.removeRoute(rd.routeDomainId(), "10.0.3.0/24");

        RouteDomain updated = routeDomainRepo.findById(rd.routeDomainId()).orElseThrow();
        assertTrue(updated.routes().isEmpty(),
                "Route should be removed from the RouteDomain");
    }

    @Test
    void removeRoute_localRouteProtection_throwsException() {
        VirtualNetwork vn = createTestVn();
        String defaultRdId = vn.defaultRouteDomainId();

        // The default RouteDomain has an immutable LOCAL route for the VN CIDR
        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> service.removeRoute(defaultRdId, "10.0.0.0/16"));

        assertTrue(ex.getMessage().toLowerCase().contains("local"),
                "Error message should mention LOCAL route protection, got: " + ex.getMessage());
    }

    @Test
    void removeRoute_notFound_throwsException() {
        VirtualNetwork vn = createTestVn();
        RouteDomain rd = service.createRouteDomain(vn.virtualNetworkId());

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.removeRoute(rd.routeDomainId(), "192.168.99.0/24"));

        assertTrue(ex.getMessage().contains("192.168.99.0/24"),
                "Error message should include the missing CIDR, got: " + ex.getMessage());
    }

    // -------------------------------------------------------------------------
    // associateSubnetToRouteDomain
    // -------------------------------------------------------------------------

    @Test
    void associateSubnetToRouteDomain_success() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = createTestSubnet(vn.virtualNetworkId());

        // Subnet starts on the default RouteDomain
        assertEquals(vn.defaultRouteDomainId(), subnet.routeDomainId(),
                "Subnet should initially use the default RouteDomain");

        RouteDomain customRd = service.createRouteDomain(vn.virtualNetworkId());
        service.associateSubnetToRouteDomain(subnet.subnetId(), customRd.routeDomainId());

        Subnet updated = subnetRepo.findById(subnet.subnetId()).orElseThrow();
        assertEquals(customRd.routeDomainId(), updated.routeDomainId(),
                "Subnet routeDomainId must be updated to the custom RouteDomain");
    }

    @Test
    void associateSubnetToRouteDomain_differentVn_throwsException() {
        VirtualNetwork vn1 = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        VirtualNetwork vn2 = service.createVirtualNetwork("acct-2", "172.16.0.0/16", "us-east-1");

        Subnet subnetInVn1 = service.createSubnet(vn1.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");
        RouteDomain rdInVn2 = service.createRouteDomain(vn2.virtualNetworkId());

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.associateSubnetToRouteDomain(subnetInVn1.subnetId(),
                        rdInVn2.routeDomainId()));

        assertTrue(ex.getMessage().toLowerCase().contains("virtualnetwork")
                        || ex.getMessage().toLowerCase().contains("virtual network")
                        || ex.getMessage().toLowerCase().contains("same"),
                "Error message should mention VirtualNetwork mismatch, got: " + ex.getMessage());
    }
}
