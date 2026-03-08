package com.mycloud.compute.agent;

import com.mycloud.compute.vmm.MockVMMConfig;
import com.mycloud.compute.vmm.MockVMMProvider;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.VirtualPacket;
import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.repository.InMemoryAttachmentRepository;
import com.mycloud.vpc.repository.InMemoryVirtualNetworkRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link HostAgent} network integration.
 *
 * Requirements: 4.3, 6.2, 6.3
 */
class HostAgentNetworkTest {

    private static final String HOST_ID = "host-test";
    private static final String INSTANCE_ID = "i-source";
    private static final String DEST_INSTANCE_ID = "i-dest";
    private static final String VN_ID = "vn-1";
    private static final int VNI = 1000;
    private static final int UNKNOWN_VNI = 9999;

    private MockVMMProvider vmmProvider;
    private FlowLogger flowLogger;
    private InMemoryVirtualNetworkRepository vnRepo;
    private InMemoryAttachmentRepository attachmentRepo;
    private ServiceRegistry serviceRegistry;

    @BeforeEach
    void setUp() {
        vmmProvider = new MockVMMProvider(new MockVMMConfig());
        flowLogger = new FlowLogger();
        vnRepo = new InMemoryVirtualNetworkRepository();
        attachmentRepo = new InMemoryAttachmentRepository();
        serviceRegistry = new ServiceRegistry(new InMemoryServiceInstanceRepository(), 30_000L);

        // Register a VirtualNetwork with VNI
        VirtualNetwork vn = new VirtualNetwork(VN_ID, "acct-1", VNI,
                null, null, null, null, "us-east-1", System.currentTimeMillis());
        vnRepo.save(vn);

        // Register destination attachment
        Attachment destAttachment = new Attachment(
                "att-dest", "subnet-1", VN_ID, "us-east-1a",
                "10.0.1.10", "aa:bb:cc:dd:ee:02", List.of("sg-1"), false,
                DEST_INSTANCE_ID, System.currentTimeMillis());
        attachmentRepo.save(destAttachment);

        // Create and start destination VM
        vmmProvider.createVM(DEST_INSTANCE_ID, 2, 1024L, "ami-test");
        vmmProvider.startVM(DEST_INSTANCE_ID);
    }

    // =========================================================================
    // Test: onEgressPacket delegates to RuntimeAdapter.forwardPacket
    // Requirements: 4.3
    // =========================================================================

    /**
     * onEgressPacket must delegate to RuntimeAdapter.forwardPacket with the correct
     * instanceId and packet.
     * Requirements: 4.3
     */
    @Test
    void onEgressPacket_delegatesToRuntimeAdapterForwardPacket() {
        TrackingRuntimeAdapter trackingAdapter = new TrackingRuntimeAdapter(vmmProvider);

        HostAgent agent = new HostAgent(
                HOST_ID, vmmProvider, trackingAdapter, serviceRegistry,
                flowLogger, vnRepo, attachmentRepo);

        VirtualPacket packet = new VirtualPacket("10.0.0.1", "10.0.0.2", "TCP", 1234, 80, new byte[0]);
        agent.onEgressPacket(INSTANCE_ID, packet);

        assertTrue(trackingAdapter.wasForwardPacketCalled(),
                "onEgressPacket should delegate to RuntimeAdapter.forwardPacket");
        assertEquals(INSTANCE_ID, trackingAdapter.getLastInstanceId(),
                "forwardPacket should be called with the correct instanceId");
        assertEquals(packet, trackingAdapter.getLastPacket(),
                "forwardPacket should be called with the correct packet");
    }

    // =========================================================================
    // Test: receiveVxlan with unknown VNI — discard and log via FlowLogger
    // Requirements: 6.2, 6.3
    // =========================================================================

    /**
     * When receiveVxlan is called with an unknown VNI, the packet must be discarded
     * and the event must be logged via FlowLogger.
     * Requirements: 6.3
     */
    @Test
    void receiveVxlan_unknownVni_discardsAndLogsViaFlowLogger() {
        TrackingRuntimeAdapter trackingAdapter = new TrackingRuntimeAdapter(vmmProvider);

        HostAgent agent = new HostAgent(
                HOST_ID, vmmProvider, trackingAdapter, serviceRegistry,
                flowLogger, vnRepo, attachmentRepo);

        VirtualPacket packet = new VirtualPacket("10.0.0.1", "10.0.1.10", "TCP", 1234, 80, new byte[0]);
        agent.receiveVxlan(UNKNOWN_VNI, packet);

        // Packet should be discarded — forwardPacket should NOT be called
        assertFalse(trackingAdapter.wasForwardPacketCalled(),
                "forwardPacket should not be called for unknown VNI");

        // FlowLogger should have received a REJECT record
        List<FlowLogRecord> records = flowLogger.getRecords();
        assertFalse(records.isEmpty(), "FlowLogger should have logged the discard event");
        assertEquals(FlowAction.REJECT, records.get(0).action(),
                "Discarded packet should be logged as REJECT");
    }

    /**
     * When receiveVxlan is called with a known VNI, the packet must be delivered
     * to the destination instance via VMMProvider.deliverPacket.
     * Requirements: 6.2
     */
    @Test
    void receiveVxlan_knownVni_deliversToDestinationInstance() {
        TrackingRuntimeAdapter trackingAdapter = new TrackingRuntimeAdapter(vmmProvider);

        HostAgent agent = new HostAgent(
                HOST_ID, vmmProvider, trackingAdapter, serviceRegistry,
                flowLogger, vnRepo, attachmentRepo);

        // Register egress callback on destination to detect delivery
        java.util.concurrent.atomic.AtomicBoolean delivered = new java.util.concurrent.atomic.AtomicBoolean(false);
        vmmProvider.interceptEgress(DEST_INSTANCE_ID, pkt -> delivered.set(true));

        VirtualPacket packet = new VirtualPacket("10.0.0.1", "10.0.1.10", "TCP", 1234, 80, new byte[0]);
        agent.receiveVxlan(VNI, packet);

        // deliverPacket triggers the egress callback on the destination
        assertTrue(delivered.get(),
                "receiveVxlan with known VNI should deliver packet to destination instance");

        // FlowLogger should NOT have logged a discard
        assertTrue(flowLogger.getRecords().isEmpty(),
                "FlowLogger should not log anything for successful delivery");
    }

    // =========================================================================
    // Test doubles
    // =========================================================================

    static class TrackingRuntimeAdapter extends RuntimeAdapter {
        private volatile boolean forwardPacketCalled = false;
        private volatile String lastInstanceId = null;
        private volatile VirtualPacket lastPacket = null;

        TrackingRuntimeAdapter(com.mycloud.compute.vmm.VMMProvider vmmProvider) {
            super(vmmProvider);
        }

        @Override
        public void forwardPacket(String sourceInstanceId, VirtualPacket packet) {
            forwardPacketCalled = true;
            lastInstanceId = sourceInstanceId;
            lastPacket = packet;
        }

        boolean wasForwardPacketCalled() { return forwardPacketCalled; }
        String getLastInstanceId() { return lastInstanceId; }
        VirtualPacket getLastPacket() { return lastPacket; }
    }
}
