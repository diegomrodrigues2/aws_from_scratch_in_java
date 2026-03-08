package com.mycloud.compute.agent;

import com.mycloud.compute.vmm.MockVMMConfig;
import com.mycloud.compute.vmm.MockVMMProvider;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowCache;
import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.PacketContext;
import com.mycloud.vpc.data.PacketPipeline;
import com.mycloud.vpc.data.VirtualPacket;
import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.repository.AttachmentRepository;
import com.mycloud.vpc.repository.InMemoryAttachmentRepository;
import com.mycloud.vpc.repository.InMemoryVirtualNetworkRepository;
import com.mycloud.vpc.repository.VirtualNetworkRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link RuntimeAdapter#forwardPacket}.
 *
 * Requirements: 3.5, 3.6, 3.7, 8.4
 */
class RuntimeAdapterForwardTest {

    private static final String HOST_ID = "host-local";
    private static final String REMOTE_HOST_ID = "host-remote";
    private static final String INSTANCE_ID = "i-source";
    private static final String DEST_INSTANCE_ID = "i-dest";
    private static final String VN_ID = "vn-1";
    private static final int VNI = 1000;

    private AttachmentRepository attachmentRepo;
    private VirtualNetworkRepository vnRepo;
    private MappingService mappingService;
    private FlowLogger flowLogger;
    private MetricsCollector metricsCollector;
    private MockVMMProvider vmmProvider;

    private VirtualPacket testPacket;
    private Attachment sourceAttachment;
    private Attachment destAttachment;

    @BeforeEach
    void setUp() {
        attachmentRepo = new InMemoryAttachmentRepository();
        vnRepo = new InMemoryVirtualNetworkRepository();
        mappingService = new MappingService();
        flowLogger = new FlowLogger();
        metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        vmmProvider = new MockVMMProvider(new MockVMMConfig());

        testPacket = new VirtualPacket("10.0.1.5", "10.0.1.10", "TCP", 12345, 80, new byte[0]);

        VirtualNetwork vn = new VirtualNetwork(VN_ID, "acct-1", VNI,
                null, null, null, null, "us-east-1", System.currentTimeMillis());
        vnRepo.save(vn);

        sourceAttachment = new Attachment(
                "att-src", "subnet-1", VN_ID, "us-east-1a",
                "10.0.1.5", "aa:bb:cc:dd:ee:01", List.of("sg-1"), true,
                INSTANCE_ID, System.currentTimeMillis());
        attachmentRepo.save(sourceAttachment);

        destAttachment = new Attachment(
                "att-dst", "subnet-1", VN_ID, "us-east-1a",
                "10.0.1.10", "aa:bb:cc:dd:ee:02", List.of("sg-1"), false,
                DEST_INSTANCE_ID, System.currentTimeMillis());
        attachmentRepo.save(destAttachment);

        // Set up destination VM as RUNNING in MockVMMProvider
        vmmProvider.createVM(DEST_INSTANCE_ID, 2, 1024L, "ami-test");
        vmmProvider.startVM(DEST_INSTANCE_ID);
    }

    // =========================================================================
    // Test: local delivery (same host)
    // Requirements: 3.5
    // =========================================================================

    /**
     * When the destination is on the same host, VMMProvider.deliverPacket must be called.
     * Requirements: 3.5
     */
    @Test
    void forwardPacket_sameHost_callsDeliverPacket() {
        // Register destination on the same host
        mappingService.register(VNI, "10.0.1.10", HOST_ID);

        AtomicBoolean deliverCalled = new AtomicBoolean(false);
        AtomicReference<String> deliveredToInstance = new AtomicReference<>();

        // Register an egress callback on the destination to detect delivery
        vmmProvider.interceptEgress(DEST_INSTANCE_ID, pkt -> {
            deliverCalled.set(true);
            deliveredToInstance.set(DEST_INSTANCE_ID);
        });

        PacketPipeline acceptingPipeline = new FixedActionPipeline(FlowAction.ACCEPT);

        RuntimeAdapter adapter = new RuntimeAdapter(
                vmmProvider,
                acceptingPipeline,
                attachmentRepo,
                mappingService,
                vnRepo,
                flowLogger,
                metricsCollector,
                new NoOpVxlanTransport(),
                HOST_ID);

        adapter.forwardPacket(INSTANCE_ID, testPacket);

        assertTrue(deliverCalled.get(), "VMMProvider.deliverPacket should have been called for same-host delivery");
    }

    // =========================================================================
    // Test: VXLAN forwarding (different host)
    // Requirements: 3.6
    // =========================================================================

    /**
     * When the destination is on a different host, VxlanTransport.send must be called
     * with the correct VNI and hostId.
     * Requirements: 3.6
     */
    @Test
    void forwardPacket_differentHost_callsVxlanTransport() {
        // Register destination on a remote host
        mappingService.register(VNI, "10.0.1.10", REMOTE_HOST_ID);

        List<String> sentToHosts = new ArrayList<>();
        List<Integer> sentVnis = new ArrayList<>();
        List<VirtualPacket> sentPackets = new ArrayList<>();

        VxlanTransport trackingTransport = (destHostId, vni, pkt) -> {
            sentToHosts.add(destHostId);
            sentVnis.add(vni);
            sentPackets.add(pkt);
        };

        PacketPipeline acceptingPipeline = new FixedActionPipeline(FlowAction.ACCEPT);

        RuntimeAdapter adapter = new RuntimeAdapter(
                vmmProvider,
                acceptingPipeline,
                attachmentRepo,
                mappingService,
                vnRepo,
                flowLogger,
                metricsCollector,
                trackingTransport,
                HOST_ID);

        adapter.forwardPacket(INSTANCE_ID, testPacket);

        assertEquals(1, sentToHosts.size(), "VxlanTransport.send should have been called once");
        assertEquals(REMOTE_HOST_ID, sentToHosts.get(0), "VxlanTransport.send should use the correct hostId");
        assertEquals(VNI, sentVnis.get(0), "VxlanTransport.send should use the correct VNI");
        assertEquals(testPacket, sentPackets.get(0), "VxlanTransport.send should forward the original packet");
    }

    // =========================================================================
    // Test: MappingService with no mapping — packet discarded, FlowLogger logs
    // Requirements: 3.7
    // =========================================================================

    /**
     * When MappingService finds no mapping for the destination, the packet must be
     * discarded and FlowLogger must log the event.
     * Requirements: 3.7
     */
    @Test
    void forwardPacket_noMapping_discardsAndLogs() {
        // No mapping registered for the destination IP
        PacketPipeline acceptingPipeline = new FixedActionPipeline(FlowAction.ACCEPT);

        RuntimeAdapter adapter = new RuntimeAdapter(
                vmmProvider,
                acceptingPipeline,
                attachmentRepo,
                mappingService,
                vnRepo,
                flowLogger,
                metricsCollector,
                new NoOpVxlanTransport(),
                HOST_ID);

        adapter.forwardPacket(INSTANCE_ID, testPacket);

        List<FlowLogRecord> records = flowLogger.getRecords();
        assertFalse(records.isEmpty(), "FlowLogger should have logged the discard event");
        FlowLogRecord record = records.get(0);
        assertEquals(FlowAction.REJECT, record.action(), "Discarded packet should be logged as REJECT");
        assertEquals(testPacket.destinationIp(), record.destinationIp(), "Log should contain destination IP");
    }

    // =========================================================================
    // Test: VxlanTransport failure — exception caught, logged via FlowLogger
    // Requirements: 8.4
    // =========================================================================

    /**
     * When VxlanTransport.send throws an exception, the exception must be caught,
     * logged via FlowLogger, and not propagated.
     * Requirements: 8.4
     */
    @Test
    void forwardPacket_vxlanTransportFailure_catchesAndLogs() {
        // Register destination on a remote host
        mappingService.register(VNI, "10.0.1.10", REMOTE_HOST_ID);

        VxlanTransport failingTransport = (destHostId, vni, pkt) -> {
            throw new RuntimeException("VXLAN network unreachable");
        };

        PacketPipeline acceptingPipeline = new FixedActionPipeline(FlowAction.ACCEPT);

        RuntimeAdapter adapter = new RuntimeAdapter(
                vmmProvider,
                acceptingPipeline,
                attachmentRepo,
                mappingService,
                vnRepo,
                flowLogger,
                metricsCollector,
                failingTransport,
                HOST_ID);

        // Must not throw
        assertDoesNotThrow(() -> adapter.forwardPacket(INSTANCE_ID, testPacket),
                "forwardPacket should not propagate VxlanTransport exceptions");

        // FlowLogger should have received a record
        assertFalse(flowLogger.getRecords().isEmpty(),
                "FlowLogger should have logged the VXLAN failure");
    }

    // =========================================================================
    // Test: processed metric is always recorded
    // Requirements: 7.4
    // =========================================================================

    /**
     * The vpc.enforcement.eastwest.processed metric must be recorded for every
     * call to forwardPacket, regardless of the pipeline decision.
     * Requirements: 7.4
     */
    @Test
    void forwardPacket_alwaysRecordsProcessedMetric() {
        mappingService.register(VNI, "10.0.1.10", REMOTE_HOST_ID);
        PacketPipeline acceptingPipeline = new FixedActionPipeline(FlowAction.ACCEPT);

        RuntimeAdapter adapter = new RuntimeAdapter(
                vmmProvider,
                acceptingPipeline,
                attachmentRepo,
                mappingService,
                vnRepo,
                flowLogger,
                metricsCollector,
                new NoOpVxlanTransport(),
                HOST_ID);

        adapter.forwardPacket(INSTANCE_ID, testPacket);

        assertTrue(metricsCollector.getGoldenSignals("vpc.enforcement.eastwest.processed").isPresent(),
                "vpc.enforcement.eastwest.processed metric should be recorded");
    }

    // =========================================================================
    // Test doubles
    // =========================================================================

    static class FixedActionPipeline extends PacketPipeline {
        private final FlowAction action;

        FixedActionPipeline(FlowAction action) {
            super(new FlowCache());
            this.action = action;
        }

        @Override
        public FlowAction processPacket(PacketContext ctx) {
            ctx.setAction(action);
            return action;
        }
    }

    static class NoOpVxlanTransport implements VxlanTransport {
        @Override
        public void send(String destHostId, int vni, VirtualPacket packet) {}
    }
}
