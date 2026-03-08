package com.mycloud.vpc.data;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.control.RuleCompiler;
import com.mycloud.vpc.intent.*;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link FlowLogger} — per-scope enable/disable and record emission.
 *
 * <p>Requirements: 11.1–11.4
 */
class FlowLoggerTest {

    private FlowLogger flowLogger;

    @BeforeEach
    void setUp() {
        flowLogger = new FlowLogger();
    }

    // -------------------------------------------------------------------------
    // Helper: build a minimal FlowLogRecord
    // -------------------------------------------------------------------------

    private FlowLogRecord record(String attachmentId) {
        return new FlowLogRecord(
                new NetworkContext(100, attachmentId),
                "10.0.1.5", "10.0.2.5", "tcp", 12345, 80,
                FlowAction.ACCEPT, 1L, 0L, System.currentTimeMillis()
        );
    }

    // =========================================================================
    // Test 1: enableForAttachment_isEnabledReturnsTrue
    // =========================================================================

    @Test
    void enableForAttachment_isEnabledReturnsTrue() {
        flowLogger.enableForAttachment("att-1");

        assertTrue(flowLogger.isEnabledForAttachment("att-1"),
                "isEnabledForAttachment should return true after enabling");
    }

    // =========================================================================
    // Test 2: disableForAttachment_isEnabledReturnsFalse
    // =========================================================================

    @Test
    void disableForAttachment_isEnabledReturnsFalse() {
        flowLogger.enableForAttachment("att-1");
        flowLogger.disableForAttachment("att-1");

        assertFalse(flowLogger.isEnabledForAttachment("att-1"),
                "isEnabledForAttachment should return false after disabling");
    }

    // =========================================================================
    // Test 3: enableForSubnet_isEnabledForSubnetReturnsTrue
    // =========================================================================

    @Test
    void enableForSubnet_isEnabledForSubnetReturnsTrue() {
        flowLogger.enableForSubnet("subnet-1");

        assertTrue(flowLogger.isEnabledForSubnet("subnet-1"),
                "isEnabledForSubnet should return true after enabling");
    }

    // =========================================================================
    // Test 4: enableForVirtualNetwork_isEnabledForVnReturnsTrue
    // =========================================================================

    @Test
    void enableForVirtualNetwork_isEnabledForVnReturnsTrue() {
        flowLogger.enableForVirtualNetwork("vn-1");

        assertTrue(flowLogger.isEnabledForVirtualNetwork("vn-1"),
                "isEnabledForVirtualNetwork should return true after enabling");
    }

    // =========================================================================
    // Test 5: log_recordIsStored
    // =========================================================================

    @Test
    void log_recordIsStored() {
        FlowLogRecord rec = record("att-1");
        flowLogger.log(rec);

        assertTrue(flowLogger.getRecords().contains(rec),
                "getRecords() should contain the logged record");
    }

    // =========================================================================
    // Test 6: log_multipleRecords_allStored
    // =========================================================================

    @Test
    void log_multipleRecords_allStored() {
        flowLogger.log(record("att-1"));
        flowLogger.log(record("att-2"));
        flowLogger.log(record("att-3"));

        assertEquals(3, flowLogger.getRecords().size(),
                "getRecords() should contain all 3 logged records");
    }

    // =========================================================================
    // Test 7: clear_removesAllRecords
    // =========================================================================

    @Test
    void clear_removesAllRecords() {
        flowLogger.log(record("att-1"));
        flowLogger.log(record("att-2"));
        flowLogger.clear();

        assertTrue(flowLogger.getRecords().isEmpty(),
                "getRecords() should be empty after clear()");
    }

    // =========================================================================
    // Test 8: pipeline_emitsFlowLog_whenAttachmentEnabled
    // =========================================================================

    /**
     * Sets up a full pipeline with FlowLogger, enables logging for the source attachment,
     * processes a packet, and verifies a FlowLogRecord was emitted.
     *
     * <p>Requirements: 11.3
     */
    @Test
    void pipeline_emitsFlowLog_whenAttachmentEnabled() {
        // --- Repositories ---
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        SubnetRepository subnetRepo = new InMemorySubnetRepository();
        AttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        RouteDomainRepository routeDomainRepo = new InMemoryRouteDomainRepository();
        SecurityGroupRepository sgRepo = new InMemorySecurityGroupRepository();
        NetworkAclRepository naclRepo = new InMemoryNetworkAclRepository();
        CompiledStateRepository compiledStateRepo = new InMemoryCompiledStateRepository();

        MappingService mappingService = new MappingService();
        LockManager lockManager = new LockManager(new InMemoryLockRepository());

        VpcService vpcService = new VpcService(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                lockManager, mappingService);

        RuleCompiler ruleCompiler = new RuleCompiler(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                compiledStateRepo);

        vpcService.setRuleCompiler(ruleCompiler);

        // --- Topology ---
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");
        Attachment att = vpcService.createAttachment(subnet.subnetId(), null, true);

        // Ensure compiled state is available for ClassificationHandler
        ruleCompiler.compile(att);

        // --- Pipeline with FlowLogger ---
        FlowCache flowCache = new FlowCache();
        PacketPipeline pipeline = new PacketPipeline(flowCache);
        pipeline.addHandler(new ClassificationHandler(attachmentRepo, vnRepo));
        pipeline.setFlowLogger(flowLogger);

        // Enable logging for the source attachment
        flowLogger.enableForAttachment(att.attachmentId());

        // --- Process a packet ---
        PacketContext ctx = new PacketContext(
                att.privateIpAddress(), "10.0.2.5", "tcp", 12345, 80);
        ctx.setSourceAttachmentId(att.attachmentId());

        pipeline.processPacket(ctx);

        // --- Verify a FlowLogRecord was emitted ---
        assertFalse(flowLogger.getRecords().isEmpty(),
                "FlowLogger should have received at least one record");

        FlowLogRecord emitted = flowLogger.getRecords().get(0);
        assertEquals(att.attachmentId(), emitted.networkContext().attachmentId(),
                "Emitted record should reference the source attachment");
        assertEquals(att.privateIpAddress(), emitted.sourceIp(),
                "Emitted record should have the correct source IP");
    }
}
