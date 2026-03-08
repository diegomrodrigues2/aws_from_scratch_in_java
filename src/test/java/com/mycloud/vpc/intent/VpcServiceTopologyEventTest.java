package com.mycloud.vpc.intent;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.vpc.control.TopologyEvent;
import com.mycloud.vpc.control.TopologyEvent.EventType;
import com.mycloud.vpc.control.TopologyEventObserver;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for topology event emission via Observer pattern in VpcService.
 *
 * <p>Requirements: 10.6
 */
class VpcServiceTopologyEventTest {

    private VpcService service;

    /** Simple observer that records received events for assertion. */
    private static class CapturingObserver implements TopologyEventObserver {
        final List<TopologyEvent> received = new ArrayList<>();

        @Override
        public void onTopologyEvent(TopologyEvent event) {
            received.add(event);
        }
    }

    @BeforeEach
    void setUp() {
        service = new VpcService(
                new InMemoryVirtualNetworkRepository(),
                new InMemorySubnetRepository(),
                new InMemoryAttachmentRepository(),
                new InMemoryRouteDomainRepository(),
                new InMemorySecurityGroupRepository(),
                new InMemoryNetworkAclRepository(),
                new LockManager(new InMemoryLockRepository()));
    }

    private VirtualNetwork createVn() {
        return service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
    }

    private Subnet createSubnet(String vnId) {
        return service.createSubnet(vnId, "10.0.1.0/24", "us-east-1a");
    }

    // -------------------------------------------------------------------------
    // ATTACHMENT_CREATED
    // -------------------------------------------------------------------------

    @Test
    void createAttachment_emitsAttachmentCreatedEvent() {
        CapturingObserver observer = new CapturingObserver();
        service.addTopologyObserver(observer);

        VirtualNetwork vn = createVn();
        Subnet subnet = createSubnet(vn.virtualNetworkId());
        Attachment att = service.createAttachment(subnet.subnetId(), null, true);

        assertEquals(1, observer.received.size());
        TopologyEvent event = observer.received.get(0);
        assertEquals(EventType.ATTACHMENT_CREATED, event.type());
        assertEquals(att.attachmentId(), event.resourceId());
        assertTrue(event.timestamp() > 0);
    }

    // -------------------------------------------------------------------------
    // ATTACHMENT_REMOVED
    // -------------------------------------------------------------------------

    @Test
    void deleteAttachment_emitsAttachmentRemovedEvent() {
        VirtualNetwork vn = createVn();
        Subnet subnet = createSubnet(vn.virtualNetworkId());
        Attachment att = service.createAttachment(subnet.subnetId(), null, true);

        CapturingObserver observer = new CapturingObserver();
        service.addTopologyObserver(observer);

        service.deleteAttachment(att.attachmentId());

        assertEquals(1, observer.received.size());
        TopologyEvent event = observer.received.get(0);
        assertEquals(EventType.ATTACHMENT_REMOVED, event.type());
        assertEquals(att.attachmentId(), event.resourceId());
    }

    // -------------------------------------------------------------------------
    // SUBNET_CHANGED — associateSubnetToRouteDomain
    // -------------------------------------------------------------------------

    @Test
    void associateSubnetToRouteDomain_emitsSubnetChangedEvent() {
        VirtualNetwork vn = createVn();
        Subnet subnet = createSubnet(vn.virtualNetworkId());
        RouteDomain customRd = service.createRouteDomain(vn.virtualNetworkId());

        CapturingObserver observer = new CapturingObserver();
        service.addTopologyObserver(observer);

        service.associateSubnetToRouteDomain(subnet.subnetId(), customRd.routeDomainId());

        assertEquals(1, observer.received.size());
        TopologyEvent event = observer.received.get(0);
        assertEquals(EventType.SUBNET_CHANGED, event.type());
        assertEquals(subnet.subnetId(), event.resourceId());
    }

    // -------------------------------------------------------------------------
    // SUBNET_CHANGED — associateSubnetToNetworkAcl
    // -------------------------------------------------------------------------

    @Test
    void associateSubnetToNetworkAcl_emitsSubnetChangedEvent() {
        VirtualNetwork vn = createVn();
        Subnet subnet = createSubnet(vn.virtualNetworkId());
        NetworkAcl customNacl = service.createNetworkAcl(vn.virtualNetworkId());

        CapturingObserver observer = new CapturingObserver();
        service.addTopologyObserver(observer);

        service.associateSubnetToNetworkAcl(subnet.subnetId(), customNacl.networkAclId());

        assertEquals(1, observer.received.size());
        TopologyEvent event = observer.received.get(0);
        assertEquals(EventType.SUBNET_CHANGED, event.type());
        assertEquals(subnet.subnetId(), event.resourceId());
    }

    // -------------------------------------------------------------------------
    // Observer registration / deregistration
    // -------------------------------------------------------------------------

    @Test
    void removedObserver_doesNotReceiveEvents() {
        CapturingObserver observer = new CapturingObserver();
        service.addTopologyObserver(observer);
        service.removeTopologyObserver(observer);

        VirtualNetwork vn = createVn();
        Subnet subnet = createSubnet(vn.virtualNetworkId());
        service.createAttachment(subnet.subnetId(), null, true);

        assertTrue(observer.received.isEmpty(), "Removed observer must not receive events");
    }

    @Test
    void multipleObservers_allReceiveEvent() {
        CapturingObserver obs1 = new CapturingObserver();
        CapturingObserver obs2 = new CapturingObserver();
        service.addTopologyObserver(obs1);
        service.addTopologyObserver(obs2);

        VirtualNetwork vn = createVn();
        Subnet subnet = createSubnet(vn.virtualNetworkId());
        service.createAttachment(subnet.subnetId(), null, true);

        assertEquals(1, obs1.received.size());
        assertEquals(1, obs2.received.size());
        assertEquals(EventType.ATTACHMENT_CREATED, obs1.received.get(0).type());
        assertEquals(EventType.ATTACHMENT_CREATED, obs2.received.get(0).type());
    }
}
