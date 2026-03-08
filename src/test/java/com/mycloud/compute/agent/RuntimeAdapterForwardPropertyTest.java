package com.mycloud.compute.agent;

import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.data.FlowAction;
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
import net.jqwik.api.*;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Property-based tests for {@link RuntimeAdapter#forwardPacket}.
 *
 * <p>Feature: dataplane-traffic-enforcement
 */
class RuntimeAdapterForwardPropertyTest {

    // =========================================================================
    // Property 7: forwardPacket constrói PacketContext correto
    // Feature: dataplane-traffic-enforcement, Property 7: forwardPacket constrói PacketContext correto
    // Validates: Requirements 3.1, 3.2
    // =========================================================================

    /**
     * <b>Validates: Requirements 3.1, 3.2</b>
     *
     * <p>For any valid VirtualPacket and any instance with an associated Attachment,
     * forwardPacket must build a PacketContext whose fields match the VirtualPacket
     * and whose sourceAttachmentId matches the Attachment's attachmentId.
     */
    @Property(tries = 100)
    void forwardPacket_buildsCorrectPacketContext(
            @ForAll("validPackets") VirtualPacket packet,
            @ForAll("attachmentIds") String attachmentId,
            @ForAll("instanceIds") String instanceId,
            @ForAll("virtualNetworkIds") String vnId
    ) {
        // Feature: dataplane-traffic-enforcement, Property 7: forwardPacket constrói PacketContext correto
        AtomicReference<PacketContext> capturedCtx = new AtomicReference<>();

        // Mock pipeline that captures the context and returns REJECT (to stop processing)
        PacketPipeline capturingPipeline = new CapturingPipeline(capturedCtx, FlowAction.REJECT);

        AttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();

        // Save a VirtualNetwork with VNI 100
        VirtualNetwork vn = new VirtualNetwork(vnId, "acct-1", 100,
                null, null, null, null, "us-east-1", System.currentTimeMillis());
        vnRepo.save(vn);

        // Save an Attachment linked to the instance and VN
        Attachment attachment = new Attachment(
                attachmentId, "subnet-1", vnId, "us-east-1a",
                "10.0.1.5", "aa:bb:cc:dd:ee:ff", List.of("sg-1"), true,
                instanceId, System.currentTimeMillis());
        attachmentRepo.save(attachment);

        FlowLogger flowLogger = new FlowLogger();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        MappingService mappingService = new MappingService();

        RuntimeAdapter adapter = new RuntimeAdapter(
                new NoOpVMMProvider(),
                capturingPipeline,
                attachmentRepo,
                mappingService,
                vnRepo,
                flowLogger,
                metricsCollector,
                new NoOpVxlanTransport(),
                "host-local");

        adapter.forwardPacket(instanceId, packet);

        PacketContext ctx = capturedCtx.get();
        if (ctx == null) {
            throw new AssertionError("PacketContext was not captured by the pipeline");
        }

        assertFieldEquals(packet.sourceIp(), ctx.getSourceIp(), "sourceIp");
        assertFieldEquals(packet.destinationIp(), ctx.getDestinationIp(), "destinationIp");
        assertFieldEquals(packet.protocol(), ctx.getProtocol(), "protocol");
        assertIntEquals(packet.sourcePort(), ctx.getSourcePort(), "sourcePort");
        assertIntEquals(packet.destinationPort(), ctx.getDestinationPort(), "destinationPort");
        assertFieldEquals(attachmentId, ctx.getSourceAttachmentId(), "sourceAttachmentId");
    }

    // =========================================================================
    // Property 8: forwardPacket registra rejeição com log e métricas
    // Feature: dataplane-traffic-enforcement, Property 8: forwardPacket registra rejeição com log e métricas
    // Validates: Requirements 3.3, 7.2, 7.4
    // =========================================================================

    /**
     * <b>Validates: Requirements 3.3, 7.2, 7.4</b>
     *
     * <p>When the PacketPipeline returns REJECT, forwardPacket must log the event
     * via FlowLogger and increment the vpc.enforcement.eastwest.rejected metric.
     */
    @Property(tries = 100)
    void forwardPacket_onReject_logsAndRecordsMetric(
            @ForAll("validPackets") VirtualPacket packet,
            @ForAll("attachmentIds") String attachmentId,
            @ForAll("instanceIds") String instanceId,
            @ForAll("virtualNetworkIds") String vnId
    ) {
        // Feature: dataplane-traffic-enforcement, Property 8: forwardPacket registra rejeição com log e métricas
        PacketPipeline rejectingPipeline = new FixedActionPipeline(FlowAction.REJECT);

        AttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();

        VirtualNetwork vn = new VirtualNetwork(vnId, "acct-1", 100,
                null, null, null, null, "us-east-1", System.currentTimeMillis());
        vnRepo.save(vn);

        Attachment attachment = new Attachment(
                attachmentId, "subnet-1", vnId, "us-east-1a",
                "10.0.1.5", "aa:bb:cc:dd:ee:ff", List.of("sg-1"), true,
                instanceId, System.currentTimeMillis());
        attachmentRepo.save(attachment);

        FlowLogger flowLogger = new FlowLogger();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        MappingService mappingService = new MappingService();

        RuntimeAdapter adapter = new RuntimeAdapter(
                new NoOpVMMProvider(),
                rejectingPipeline,
                attachmentRepo,
                mappingService,
                vnRepo,
                flowLogger,
                metricsCollector,
                new NoOpVxlanTransport(),
                "host-local");

        adapter.forwardPacket(instanceId, packet);

        // FlowLogger must have received at least one record
        List<FlowLogRecord> records = flowLogger.getRecords();
        if (records.isEmpty()) {
            throw new AssertionError("FlowLogger should have received a record on REJECT");
        }

        // MetricsCollector must have recorded the rejected metric
        boolean rejectedMetricRecorded = metricsCollector
                .getGoldenSignals("vpc.enforcement.eastwest.rejected")
                .isPresent();
        if (!rejectedMetricRecorded) {
            throw new AssertionError("MetricsCollector should have recorded vpc.enforcement.eastwest.rejected");
        }
    }

    // =========================================================================
    // Property 9: forwardPacket resolve destino via MappingService após ACCEPT
    // Feature: dataplane-traffic-enforcement, Property 9: forwardPacket resolve destino via MappingService após ACCEPT
    // Validates: Requirements 3.4, 6.4
    // =========================================================================

    /**
     * <b>Validates: Requirements 3.4, 6.4</b>
     *
     * <p>When the PacketPipeline returns ACCEPT, forwardPacket must invoke
     * MappingService.resolve with the correct VNI from the VirtualNetwork of the source Attachment.
     */
    @Property(tries = 100)
    void forwardPacket_onAccept_resolvesMappingWithCorrectVni(
            @ForAll("validPackets") VirtualPacket packet,
            @ForAll("attachmentIds") String attachmentId,
            @ForAll("instanceIds") String instanceId,
            @ForAll("virtualNetworkIds") String vnId,
            @ForAll("vnis") int vni
    ) {
        // Feature: dataplane-traffic-enforcement, Property 9: forwardPacket resolve destino via MappingService após ACCEPT
        PacketPipeline acceptingPipeline = new FixedActionPipeline(FlowAction.ACCEPT);

        AttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();

        VirtualNetwork vn = new VirtualNetwork(vnId, "acct-1", vni,
                null, null, null, null, "us-east-1", System.currentTimeMillis());
        vnRepo.save(vn);

        Attachment attachment = new Attachment(
                attachmentId, "subnet-1", vnId, "us-east-1a",
                "10.0.1.5", "aa:bb:cc:dd:ee:ff", List.of("sg-1"), true,
                instanceId, System.currentTimeMillis());
        attachmentRepo.save(attachment);

        // Use a tracking MappingService to verify the VNI used in resolve()
        TrackingMappingService trackingMappingService = new TrackingMappingService();

        FlowLogger flowLogger = new FlowLogger();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());

        RuntimeAdapter adapter = new RuntimeAdapter(
                new NoOpVMMProvider(),
                acceptingPipeline,
                attachmentRepo,
                trackingMappingService,
                vnRepo,
                flowLogger,
                metricsCollector,
                new NoOpVxlanTransport(),
                "host-local");

        adapter.forwardPacket(instanceId, packet);

        // MappingService.resolve must have been called with the correct VNI
        if (!trackingMappingService.wasResolveCalled()) {
            throw new AssertionError("MappingService.resolve should have been called after ACCEPT");
        }
        if (trackingMappingService.getLastResolvedVni() != vni) {
            throw new AssertionError(
                    "MappingService.resolve called with VNI " + trackingMappingService.getLastResolvedVni()
                    + " but expected " + vni);
        }
        assertFieldEquals(packet.destinationIp(), trackingMappingService.getLastResolvedIp(), "destinationIp in resolve");
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    @Provide
    Arbitrary<VirtualPacket> validPackets() {
        return Arbitraries.integers().between(1, 254)
                .flatMap(a -> Arbitraries.integers().between(0, 255)
                        .flatMap(b -> Arbitraries.integers().between(0, 255)
                                .flatMap(c -> Arbitraries.integers().between(1, 254)
                                        .map(d -> a + "." + b + "." + c + "." + d))))
                .flatMap(srcIp ->
                        Arbitraries.integers().between(1, 254)
                                .flatMap(a -> Arbitraries.integers().between(0, 255)
                                        .flatMap(b -> Arbitraries.integers().between(0, 255)
                                                .flatMap(c -> Arbitraries.integers().between(1, 254)
                                                        .map(d -> a + "." + b + "." + c + "." + d))))
                                .flatMap(dstIp ->
                                        Arbitraries.of("TCP", "UDP", "ICMP")
                                                .flatMap(proto ->
                                                        Arbitraries.integers().between(0, 65535)
                                                                .flatMap(sp ->
                                                                        Arbitraries.integers().between(0, 65535)
                                                                                .map(dp -> new VirtualPacket(
                                                                                        srcIp, dstIp, proto, sp, dp, new byte[0]))))));
    }

    @Provide
    Arbitrary<String> attachmentIds() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(4).ofMaxLength(12)
                .map(s -> "att-" + s);
    }

    @Provide
    Arbitrary<String> instanceIds() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(4).ofMaxLength(12)
                .map(s -> "i-" + s);
    }

    @Provide
    Arbitrary<String> virtualNetworkIds() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(4).ofMaxLength(12)
                .map(s -> "vn-" + s);
    }

    @Provide
    Arbitrary<Integer> vnis() {
        return Arbitraries.integers().between(1, 16777215);
    }

    // =========================================================================
    // Assertion helpers
    // =========================================================================

    private static void assertFieldEquals(Object expected, Object actual, String field) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(
                    "Field '" + field + "': expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void assertIntEquals(int expected, int actual, String field) {
        if (expected != actual) {
            throw new AssertionError(
                    "Field '" + field + "': expected <" + expected + "> but was <" + actual + ">");
        }
    }

    // =========================================================================
    // Test doubles
    // =========================================================================

    /** Pipeline that captures the PacketContext passed to processPacket and returns a fixed action. */
    static class CapturingPipeline extends PacketPipeline {
        private final AtomicReference<PacketContext> capture;
        private final FlowAction action;

        CapturingPipeline(AtomicReference<PacketContext> capture, FlowAction action) {
            super(new com.mycloud.vpc.data.FlowCache());
            this.capture = capture;
            this.action = action;
        }

        @Override
        public FlowAction processPacket(PacketContext ctx) {
            capture.set(ctx);
            ctx.setAction(action);
            return action;
        }
    }

    /** Pipeline that always returns a fixed FlowAction. */
    static class FixedActionPipeline extends PacketPipeline {
        private final FlowAction action;

        FixedActionPipeline(FlowAction action) {
            super(new com.mycloud.vpc.data.FlowCache());
            this.action = action;
        }

        @Override
        public FlowAction processPacket(PacketContext ctx) {
            ctx.setAction(action);
            return action;
        }
    }

    /** MappingService subclass that tracks resolve() calls. */
    static class TrackingMappingService extends MappingService {
        private boolean resolveCalled = false;
        private int lastVni = -1;
        private String lastIp = null;

        @Override
        public java.util.Optional<com.mycloud.vpc.control.MappingEntry> resolve(int vni, String privateIp) {
            resolveCalled = true;
            lastVni = vni;
            lastIp = privateIp;
            return java.util.Optional.empty(); // no mapping — packet will be discarded
        }

        boolean wasResolveCalled() { return resolveCalled; }
        int getLastResolvedVni() { return lastVni; }
        String getLastResolvedIp() { return lastIp; }
    }

    /** No-op VMMProvider for tests that don't need VMM interaction. */
    static class NoOpVMMProvider implements com.mycloud.compute.vmm.VMMProvider {
        @Override public com.mycloud.compute.vmm.VirtualMachine createVM(String id, int cpus, long mem, String img) { return null; }
        @Override public void startVM(String id) {}
        @Override public void stopVM(String id) {}
        @Override public void rebootVM(String id) {}
        @Override public void terminateVM(String id) {}
        @Override public com.mycloud.compute.vmm.VMStatus getVMStatus(String id) { return com.mycloud.compute.vmm.VMStatus.RUNNING; }
        @Override public void attachDisk(String id, com.mycloud.compute.vmm.VirtualDisk disk) {}
        @Override public void detachDisk(String id, String diskId) {}
        @Override public void attachNetworkDevice(String id, com.mycloud.compute.vmm.VirtualNetworkDevice dev) {}
        @Override public void detachNetworkDevice(String id, String devId) {}
        @Override public void interceptEgress(String id, java.util.function.Consumer<VirtualPacket> cb) {}
        @Override public void deliverPacket(String id, VirtualPacket pkt) {}
    }

    /** No-op VxlanTransport for tests that don't need VXLAN. */
    static class NoOpVxlanTransport implements VxlanTransport {
        @Override public void send(String destHostId, int vni, VirtualPacket packet) {}
    }
}
