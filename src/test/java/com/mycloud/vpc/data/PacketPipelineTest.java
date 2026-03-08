package com.mycloud.vpc.data;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.control.RuleCompiler;
import com.mycloud.vpc.intent.*;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link PacketPipeline} end-to-end traversal.
 *
 * <p>Uses VpcService + RuleCompiler + MappingService to set up a realistic environment
 * with compiled state and registered mappings, then drives packets through the full
 * Classification → NACL → Routing → SG → Forwarding chain.
 *
 * <p>Requirements: 9.1–9.9
 */
class PacketPipelineTest {

    // --- Repositories ---
    private VirtualNetworkRepository vnRepo;
    private SubnetRepository subnetRepo;
    private AttachmentRepository attachmentRepo;
    private RouteDomainRepository routeDomainRepo;
    private SecurityGroupRepository sgRepo;
    private NetworkAclRepository naclRepo;
    private CompiledStateRepository compiledStateRepo;

    // --- Services ---
    private VpcService vpcService;
    private RuleCompiler ruleCompiler;
    private MappingService mappingService;

    @BeforeEach
    void setUp() {
        vnRepo = new InMemoryVirtualNetworkRepository();
        subnetRepo = new InMemorySubnetRepository();
        attachmentRepo = new InMemoryAttachmentRepository();
        routeDomainRepo = new InMemoryRouteDomainRepository();
        sgRepo = new InMemorySecurityGroupRepository();
        naclRepo = new InMemoryNetworkAclRepository();
        compiledStateRepo = new InMemoryCompiledStateRepository();

        mappingService = new MappingService();

        LockManager lockManager = new LockManager(new InMemoryLockRepository());

        vpcService = new VpcService(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                lockManager, mappingService);

        ruleCompiler = new RuleCompiler(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                compiledStateRepo);

        vpcService.setRuleCompiler(ruleCompiler);
    }

    // -------------------------------------------------------------------------
    // Helper: build a full pipeline with all 5 handlers
    // -------------------------------------------------------------------------

    private PacketPipeline buildFullPipeline() {
        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);

        pipeline.addHandler(new ClassificationHandler(attachmentRepo, vnRepo));
        pipeline.addHandler(new NetworkAclHandler(compiledStateRepo));
        pipeline.addHandler(new RoutingHandler(compiledStateRepo));
        pipeline.addHandler(new SecurityGroupHandler(
                compiledStateRepo, new DefaultSGEvaluator(), new ConntrackTable()));
        pipeline.addHandler(new ForwardingHandler(mappingService));

        return pipeline;
    }

    // -------------------------------------------------------------------------
    // Helper: build a PacketContext with sourceAttachmentId pre-set
    // -------------------------------------------------------------------------

    private PacketContext packet(String srcIp, String dstIp, String srcAttachmentId) {
        PacketContext ctx = new PacketContext(srcIp, dstIp, "tcp", 12345, 80);
        ctx.setSourceAttachmentId(srcAttachmentId);
        return ctx;
    }

    // =========================================================================
    // Test 1: fullPipeline_allowedPacket_returnsAccept
    // =========================================================================

    /**
     * Full pipeline with two attachments in the same subnet.
     * Default NACL (ALLOW ALL), default SG (empty rules → fail-open via conntrack miss,
     * but the default SG has no rules so SG will deny unless we add an ALLOW rule).
     *
     * <p>We add an ALLOW ALL ingress rule to the default SG so the packet passes SG.
     * The destination is registered in MappingService, so Forwarding resolves it.
     */
    @Test
    void fullPipeline_allowedPacket_returnsAccept() {
        // Set up VN + subnet + 2 attachments
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        // Add ALLOW ALL ingress rule to the default SG so packets pass SG evaluation
        CidrBlock allCidr = CidrBlock.parse("0.0.0.0/0");
        SecurityGroupRule allowAll = new SecurityGroupRule(
                UUID.randomUUID().toString(), "-1", 0, 65535, allCidr, RuleAction.ALLOW);
        vpcService.addSecurityGroupRule(vn.defaultSecurityGroupId(), allowAll, RuleDirection.INGRESS);

        Attachment att1 = vpcService.createAttachment(subnet.subnetId(), null, true);
        Attachment att2 = vpcService.createAttachment(subnet.subnetId(), null, false);

        // Compile state for att1 (VpcService already compiled via setRuleCompiler, but recompile to be sure)
        ruleCompiler.compile(att1);

        // Register att2's IP in MappingService so ForwardingHandler can resolve it
        mappingService.register(vn.vni(), att2.privateIpAddress(), "host-B");

        PacketPipeline pipeline = buildFullPipeline();
        PacketContext ctx = packet(att1.privateIpAddress(), att2.privateIpAddress(), att1.attachmentId());

        FlowAction result = pipeline.processPacket(ctx);

        assertEquals(FlowAction.ACCEPT, result,
                "Packet from att1 to att2 should be ACCEPT; rejection reason: " + ctx.getRejectionReason());
    }

    // =========================================================================
    // Test 2: fullPipeline_naclDeny_returnsReject
    // =========================================================================

    /**
     * Custom NACL with a DENY rule for the source IP causes the packet to be rejected
     * at the NACL stage before reaching Routing or SG.
     */
    @Test
    void fullPipeline_naclDeny_returnsReject() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.1.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.1.1.0/24", "us-east-1a");

        // Create a custom NACL with a DENY rule for the source IP range
        NetworkAcl customNacl = vpcService.createNetworkAcl(vn.virtualNetworkId());
        CidrBlock srcCidr = CidrBlock.parse("10.1.1.0/24"); // covers the source IP
        vpcService.addNetworkAclRule(customNacl.networkAclId(),
                new NetworkAclRule(50, RuleDirection.INGRESS, "-1", 0, 65535, srcCidr, RuleAction.DENY));

        // Associate the custom NACL to the subnet
        vpcService.associateSubnetToNetworkAcl(subnet.subnetId(), customNacl.networkAclId());

        Attachment att = vpcService.createAttachment(subnet.subnetId(), null, true);

        // Compile state after NACL association
        ruleCompiler.compile(att);

        PacketPipeline pipeline = buildFullPipeline();
        PacketContext ctx = packet(att.privateIpAddress(), "10.1.1.200", att.attachmentId());

        FlowAction result = pipeline.processPacket(ctx);

        assertEquals(FlowAction.REJECT, result, "NACL DENY rule should reject the packet");
        assertNotNull(ctx.getRejectionReason(), "Rejection reason must be set");
        assertTrue(ctx.getRejectionReason().toLowerCase().contains("deny")
                || ctx.getRejectionReason().toLowerCase().contains("nacl"),
                "Rejection reason should mention NACL or DENY, got: " + ctx.getRejectionReason());
    }

    // =========================================================================
    // Test 3: fullPipeline_blackholeRoute_returnsReject
    // =========================================================================

    /**
     * A BLACKHOLE route for the destination CIDR causes the packet to be rejected
     * at the Routing stage.
     */
    @Test
    void fullPipeline_blackholeRoute_returnsReject() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.2.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.2.1.0/24", "us-east-1a");
        Attachment att = vpcService.createAttachment(subnet.subnetId(), null, true);

        // Add a BLACKHOLE route for the destination subnet CIDR
        String destCidr = "10.2.2.0/24";
        vpcService.addRoute(vn.defaultRouteDomainId(), destCidr,
                new NextHopIntent(NextHopType.BLACKHOLE, null));

        // Recompile after adding the BLACKHOLE route
        ruleCompiler.compile(att);

        PacketPipeline pipeline = buildFullPipeline();
        // Destination IP falls within the BLACKHOLE CIDR
        PacketContext ctx = packet(att.privateIpAddress(), "10.2.2.5", att.attachmentId());

        FlowAction result = pipeline.processPacket(ctx);

        assertEquals(FlowAction.REJECT, result, "BLACKHOLE route should reject the packet");
        assertNotNull(ctx.getRejectionReason());
        assertTrue(ctx.getRejectionReason().toLowerCase().contains("blackhole"),
                "Rejection reason should mention BLACKHOLE, got: " + ctx.getRejectionReason());
    }

    // =========================================================================
    // Test 4: fullPipeline_unknownDestination_returnsReject
    // =========================================================================

    /**
     * Destination IP is not registered in MappingService — ForwardingHandler rejects.
     */
    @Test
    void fullPipeline_unknownDestination_returnsReject() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.3.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.3.1.0/24", "us-east-1a");

        // Add ALLOW ALL ingress rule so SG passes
        CidrBlock allCidr = CidrBlock.parse("0.0.0.0/0");
        SecurityGroupRule allowAll = new SecurityGroupRule(
                UUID.randomUUID().toString(), "-1", 0, 65535, allCidr, RuleAction.ALLOW);
        vpcService.addSecurityGroupRule(vn.defaultSecurityGroupId(), allowAll, RuleDirection.INGRESS);

        Attachment att = vpcService.createAttachment(subnet.subnetId(), null, true);
        ruleCompiler.compile(att);

        // Intentionally do NOT register the destination IP in MappingService
        String unknownDstIp = "10.3.1.200";

        PacketPipeline pipeline = buildFullPipeline();
        PacketContext ctx = packet(att.privateIpAddress(), unknownDstIp, att.attachmentId());

        FlowAction result = pipeline.processPacket(ctx);

        assertEquals(FlowAction.REJECT, result, "Unknown destination should be rejected by ForwardingHandler");
        assertNotNull(ctx.getRejectionReason());
        assertTrue(ctx.getRejectionReason().toLowerCase().contains("unknown")
                || ctx.getRejectionReason().toLowerCase().contains("destination"),
                "Rejection reason should mention unknown destination, got: " + ctx.getRejectionReason());
    }

    // =========================================================================
    // Test 5: fastPath_secondPacketUsesCache
    // =========================================================================

    /**
     * After the first packet completes the pipeline, the FlowCache is populated.
     * The second identical packet hits the cache (fast-path) and returns the same result.
     */
    @Test
    void fastPath_secondPacketUsesCache() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.4.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.4.1.0/24", "us-east-1a");

        // Add ALLOW ALL ingress rule
        CidrBlock allCidr = CidrBlock.parse("0.0.0.0/0");
        SecurityGroupRule allowAll = new SecurityGroupRule(
                UUID.randomUUID().toString(), "-1", 0, 65535, allCidr, RuleAction.ALLOW);
        vpcService.addSecurityGroupRule(vn.defaultSecurityGroupId(), allowAll, RuleDirection.INGRESS);

        Attachment att1 = vpcService.createAttachment(subnet.subnetId(), null, true);
        Attachment att2 = vpcService.createAttachment(subnet.subnetId(), null, false);
        ruleCompiler.compile(att1);
        mappingService.register(vn.vni(), att2.privateIpAddress(), "host-B");

        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);
        pipeline.addHandler(new ClassificationHandler(attachmentRepo, vnRepo));
        pipeline.addHandler(new NetworkAclHandler(compiledStateRepo));
        pipeline.addHandler(new RoutingHandler(compiledStateRepo));
        pipeline.addHandler(new SecurityGroupHandler(
                compiledStateRepo, new DefaultSGEvaluator(), new ConntrackTable()));
        pipeline.addHandler(new ForwardingHandler(mappingService));

        // First packet — slow path, populates cache
        PacketContext ctx1 = packet(att1.privateIpAddress(), att2.privateIpAddress(), att1.attachmentId());
        FlowAction result1 = pipeline.processPacket(ctx1);
        assertEquals(FlowAction.ACCEPT, result1, "First packet should be ACCEPT");

        // Cache should now have an entry
        assertTrue(flowCache.size() > 0, "FlowCache must have at least one entry after first packet");

        // Second packet — same 5-tuple, should hit cache
        PacketContext ctx2 = packet(att1.privateIpAddress(), att2.privateIpAddress(), att1.attachmentId());
        FlowAction result2 = pipeline.processPacket(ctx2);
        assertEquals(FlowAction.ACCEPT, result2, "Second packet (cache hit) should also be ACCEPT");
    }

    // =========================================================================
    // Test 6: addHandler_removeHandler_changesChain
    // =========================================================================

    /**
     * Verifies that addHandler and removeHandler correctly update the handler count.
     */
    @Test
    void addHandler_removeHandler_changesChain() {
        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);

        // Start with 1 handler
        pipeline.addHandler(new ClassificationHandler(attachmentRepo, vnRepo));
        assertEquals(1, pipeline.handlerCount(), "Pipeline should have 1 handler");

        // Add a second handler
        pipeline.addHandler(new NetworkAclHandler(compiledStateRepo));
        assertEquals(2, pipeline.handlerCount(), "Pipeline should have 2 handlers after addHandler");

        // Remove by name
        pipeline.removeHandler("NetworkAclHandler");
        assertEquals(1, pipeline.handlerCount(), "Pipeline should have 1 handler after removeHandler");
    }

    // =========================================================================
    // Test 7: emptyPipeline_returnsAccept
    // =========================================================================

    /**
     * An empty pipeline (no handlers) should return ACCEPT by default.
     */
    @Test
    void emptyPipeline_returnsAccept() {
        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);

        PacketContext ctx = new PacketContext("10.0.0.1", "10.0.0.2", "tcp", 1234, 80);

        FlowAction result = pipeline.processPacket(ctx);

        assertEquals(FlowAction.ACCEPT, result, "Empty pipeline should return ACCEPT");
    }

    // =========================================================================
    // Test 8: metrics_packetsProcessed_incrementsOnEachPacket
    // =========================================================================

    /**
     * Verifies that MetricsCollector records a request for each processed packet
     * under the "vpc.pipeline.packets.processed" service name.
     * Requirements: 11.4
     */
    @Test
    void metrics_packetsProcessed_incrementsOnEachPacket() {
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);
        pipeline.setMetricsCollector(metricsCollector);

        // Process 3 packets through the empty pipeline (ACCEPT by default)
        for (int i = 0; i < 3; i++) {
            pipeline.processPacket(new PacketContext("10.0.0.1", "10.0.0.2", "tcp", 1000 + i, 80));
        }

        // Traffic rate should be > 0 for the processed metric
        assertTrue(
            metricsCollector.getGoldenSignals("vpc.pipeline.packets.processed").isPresent(),
            "MetricsCollector should have recorded vpc.pipeline.packets.processed"
        );
    }

    // =========================================================================
    // Test 9: metrics_packetsRejected_recordedOnReject
    // =========================================================================

    /**
     * Verifies that a rejected packet increments the "vpc.pipeline.packets.rejected" metric.
     * Requirements: 11.4
     */
    @Test
    void metrics_packetsRejected_recordedOnReject() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-metrics", "10.5.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.5.1.0/24", "us-east-1a");

        // Custom NACL with DENY rule to force rejection
        NetworkAcl customNacl = vpcService.createNetworkAcl(vn.virtualNetworkId());
        vpcService.addNetworkAclRule(customNacl.networkAclId(),
                new NetworkAclRule(10, RuleDirection.INGRESS, "-1", 0, 65535,
                        CidrBlock.parse("10.5.1.0/24"), RuleAction.DENY));
        vpcService.associateSubnetToNetworkAcl(subnet.subnetId(), customNacl.networkAclId());

        Attachment att = vpcService.createAttachment(subnet.subnetId(), null, true);
        ruleCompiler.compile(att);

        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        PacketPipeline pipeline = buildFullPipeline();
        pipeline.setMetricsCollector(metricsCollector);

        PacketContext ctx = packet(att.privateIpAddress(), "10.5.1.200", att.attachmentId());
        FlowAction result = pipeline.processPacket(ctx);

        assertEquals(FlowAction.REJECT, result, "Packet should be rejected by NACL");
        assertTrue(
            metricsCollector.getGoldenSignals("vpc.pipeline.packets.rejected").isPresent(),
            "MetricsCollector should have recorded vpc.pipeline.packets.rejected"
        );
    }

    // =========================================================================
    // Test 10: metrics_latency_recordedForEachPacket
    // =========================================================================

    /**
     * Verifies that pipeline latency is recorded for each processed packet.
     * Requirements: 11.4
     */
    @Test
    void metrics_latency_recordedForEachPacket() {
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);
        pipeline.setMetricsCollector(metricsCollector);

        pipeline.processPacket(new PacketContext("10.0.0.1", "10.0.0.2", "tcp", 1234, 80));

        assertTrue(
            metricsCollector.getGoldenSignals("vpc.pipeline.latency.ms").isPresent(),
            "MetricsCollector should have recorded vpc.pipeline.latency.ms"
        );
    }

    // =========================================================================
    // Test 11: metrics_cacheHitRate_recordedOnFastPath
    // =========================================================================

    /**
     * Verifies that cache hits are tracked and the cache hit rate saturation metric
     * is recorded when a packet takes the fast-path.
     * Requirements: 11.4
     */
    @Test
    void metrics_cacheHitRate_recordedOnFastPath() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-metrics2", "10.6.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.6.1.0/24", "us-east-1a");

        CidrBlock allCidr = CidrBlock.parse("0.0.0.0/0");
        SecurityGroupRule allowAll = new SecurityGroupRule(
                UUID.randomUUID().toString(), "-1", 0, 65535, allCidr, RuleAction.ALLOW);
        vpcService.addSecurityGroupRule(vn.defaultSecurityGroupId(), allowAll, RuleDirection.INGRESS);

        Attachment att1 = vpcService.createAttachment(subnet.subnetId(), null, true);
        Attachment att2 = vpcService.createAttachment(subnet.subnetId(), null, false);
        ruleCompiler.compile(att1);
        mappingService.register(vn.vni(), att2.privateIpAddress(), "host-C");

        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);
        pipeline.setMetricsCollector(metricsCollector);
        pipeline.addHandler(new ClassificationHandler(attachmentRepo, vnRepo));
        pipeline.addHandler(new NetworkAclHandler(compiledStateRepo));
        pipeline.addHandler(new RoutingHandler(compiledStateRepo));
        pipeline.addHandler(new SecurityGroupHandler(
                compiledStateRepo, new DefaultSGEvaluator(), new ConntrackTable()));
        pipeline.addHandler(new ForwardingHandler(mappingService));

        // First packet — slow path, populates cache
        PacketContext ctx1 = packet(att1.privateIpAddress(), att2.privateIpAddress(), att1.attachmentId());
        pipeline.processPacket(ctx1);

        // Second packet — fast path (cache hit)
        PacketContext ctx2 = packet(att1.privateIpAddress(), att2.privateIpAddress(), att1.attachmentId());
        pipeline.processPacket(ctx2);

        // Cache hit metric should be recorded
        assertTrue(
            metricsCollector.getGoldenSignals("vpc.pipeline.cache.hits").isPresent(),
            "MetricsCollector should have recorded vpc.pipeline.cache.hits after a cache hit"
        );
    }

    // =========================================================================
    // Test 12: metrics_nullCollector_doesNotThrow
    // =========================================================================

    /**
     * Verifies that the pipeline works correctly when no MetricsCollector is set (null-safe).
     * Requirements: 11.4
     */
    @Test
    void metrics_nullCollector_doesNotThrow() {
        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);
        // No metricsCollector set — should not throw

        assertDoesNotThrow(() ->
            pipeline.processPacket(new PacketContext("10.0.0.1", "10.0.0.2", "tcp", 1234, 80)),
            "Pipeline without MetricsCollector should not throw"
        );
    }
}
