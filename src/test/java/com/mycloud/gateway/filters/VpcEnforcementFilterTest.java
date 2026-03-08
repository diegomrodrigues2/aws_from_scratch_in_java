package com.mycloud.gateway.filters;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowCache;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.PacketContext;
import com.mycloud.vpc.data.PacketPipeline;
import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.repository.AttachmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link VpcEnforcementFilter}.
 *
 * <p>Requirements: 5.1, 5.7, 5.8, 5.9
 */
class VpcEnforcementFilterTest {

    private static final String INSTANCE_ID = "i-test-instance";
    private static final String ATTACHMENT_ID = "att-test";
    private static final String PRIVATE_IP = "10.0.1.5";

    private FlowLogger flowLogger;
    private MetricsCollector metricsCollector;
    private Attachment testAttachment;

    @BeforeEach
    void setUp() {
        flowLogger = new FlowLogger();
        metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        testAttachment = new Attachment(
                ATTACHMENT_ID, "subnet-1", "vn-1", "us-east-1a",
                PRIVATE_IP, "aa:bb:cc:dd:ee:ff", List.of("sg-1"), true,
                INSTANCE_ID, System.currentTimeMillis());
    }

    // =========================================================================
    // Test: getOrder() returns 45
    // Requirements: 5.1
    // =========================================================================

    /**
     * VpcEnforcementFilter must have order 45 to execute after RoutingFilter (40).
     * Requirements: 5.1
     */
    @Test
    void getOrder_returns45() {
        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                new NoOpPipeline(), new EmptyAttachmentRepository(), flowLogger, metricsCollector);
        assertEquals(45, filter.getOrder());
    }

    // =========================================================================
    // Test: passthrough when routing.targetInstance is absent
    // Requirements: 5.7
    // =========================================================================

    /**
     * When routing.targetInstance attribute is absent, the filter must call chain.doFilter()
     * without applying enforcement.
     * Requirements: 5.7
     */
    @Test
    void doFilter_noTargetInstance_passesThrough() throws Exception {
        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                new NoOpPipeline(), new EmptyAttachmentRepository(), flowLogger, metricsCollector);

        // Request without routing.targetInstance attribute
        GatewayRequest request = new GatewayRequest("GET", "/api/test", Map.of(), new byte[0]);
        GatewayResponse response = new GatewayResponse();
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        FilterChain chain = new FilterChain(List.of(new ChainTracker(chainCalled)));

        filter.doFilter(request, response, chain);

        assertTrue(chainCalled.get(), "chain.doFilter() must be called when routing.targetInstance is absent");
        assertEquals(200, response.getStatusCode(), "Status must remain 200 on passthrough");
    }

    // =========================================================================
    // Test: passthrough (fail-open) when Attachment is not found
    // Requirements: 5.8
    // =========================================================================

    /**
     * When the AttachmentRepository returns an empty list for the target instance,
     * the filter must call chain.doFilter() (fail-open) and log a warning.
     * Requirements: 5.8
     */
    @Test
    void doFilter_attachmentNotFound_failsOpen() throws Exception {
        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                new NoOpPipeline(), new EmptyAttachmentRepository(), flowLogger, metricsCollector);

        GatewayRequest request = buildRequestWithTarget(INSTANCE_ID, Map.of());
        GatewayResponse response = new GatewayResponse();
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        FilterChain chain = new FilterChain(List.of(new ChainTracker(chainCalled)));

        filter.doFilter(request, response, chain);

        assertTrue(chainCalled.get(), "chain.doFilter() must be called (fail-open) when Attachment is not found");
        assertEquals(200, response.getStatusCode(), "Status must remain 200 on fail-open passthrough");
    }

    // =========================================================================
    // Test: absent X-Forwarded-For results in sourceIp "0.0.0.0"
    // Requirements: 5.9
    // =========================================================================

    /**
     * When X-Forwarded-For header is absent, the PacketContext must use "0.0.0.0" as sourceIp.
     * Requirements: 5.9
     */
    @Test
    void doFilter_noXForwardedFor_usesDefaultSourceIp() throws Exception {
        AtomicReference<PacketContext> capturedCtx = new AtomicReference<>();
        CapturingPipeline pipeline = new CapturingPipeline(capturedCtx, FlowAction.ACCEPT);

        StubAttachmentRepository attachmentRepo = new StubAttachmentRepository(List.of(testAttachment));
        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                pipeline, attachmentRepo, flowLogger, metricsCollector);

        // Request without X-Forwarded-For header
        GatewayRequest request = buildRequestWithTarget(INSTANCE_ID, Map.of());
        GatewayResponse response = new GatewayResponse();
        FilterChain chain = new FilterChain(List.of());

        filter.doFilter(request, response, chain);

        PacketContext ctx = capturedCtx.get();
        assertNotNull(ctx, "PacketContext must be captured");
        assertEquals("0.0.0.0", ctx.getSourceIp(),
                "sourceIp must be '0.0.0.0' when X-Forwarded-For is absent");
    }

    // =========================================================================
    // Test: Host header with port is parsed correctly
    // Requirements: 5.4
    // =========================================================================

    /**
     * When Host header contains a port (e.g. "example.com:8443"), the destinationPort
     * must be extracted correctly.
     * Requirements: 5.4
     */
    @Test
    void doFilter_hostWithPort_extractsPort() throws Exception {
        AtomicReference<PacketContext> capturedCtx = new AtomicReference<>();
        CapturingPipeline pipeline = new CapturingPipeline(capturedCtx, FlowAction.ACCEPT);

        StubAttachmentRepository attachmentRepo = new StubAttachmentRepository(List.of(testAttachment));
        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                pipeline, attachmentRepo, flowLogger, metricsCollector);

        GatewayRequest request = buildRequestWithTarget(INSTANCE_ID, Map.of("Host", "example.com:8443"));
        GatewayResponse response = new GatewayResponse();
        FilterChain chain = new FilterChain(List.of());

        filter.doFilter(request, response, chain);

        PacketContext ctx = capturedCtx.get();
        assertNotNull(ctx, "PacketContext must be captured");
        assertEquals(8443, ctx.getDestinationPort(), "destinationPort must be extracted from Host header");
    }

    // =========================================================================
    // Test: Host header without port defaults to 80
    // Requirements: 5.4
    // =========================================================================

    /**
     * When Host header has no port, destinationPort must default to 80.
     * Requirements: 5.4
     */
    @Test
    void doFilter_hostWithoutPort_defaultsTo80() throws Exception {
        AtomicReference<PacketContext> capturedCtx = new AtomicReference<>();
        CapturingPipeline pipeline = new CapturingPipeline(capturedCtx, FlowAction.ACCEPT);

        StubAttachmentRepository attachmentRepo = new StubAttachmentRepository(List.of(testAttachment));
        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                pipeline, attachmentRepo, flowLogger, metricsCollector);

        GatewayRequest request = buildRequestWithTarget(INSTANCE_ID, Map.of("Host", "example.com"));
        GatewayResponse response = new GatewayResponse();
        FilterChain chain = new FilterChain(List.of());

        filter.doFilter(request, response, chain);

        PacketContext ctx = capturedCtx.get();
        assertNotNull(ctx, "PacketContext must be captured");
        assertEquals(80, ctx.getDestinationPort(), "destinationPort must default to 80 when Host has no port");
    }

    // =========================================================================
    // Helper methods
    // =========================================================================

    private GatewayRequest buildRequestWithTarget(String instanceId, Map<String, String> extraHeaders) {
        Map<String, String> headers = new HashMap<>(extraHeaders);
        GatewayRequest request = new GatewayRequest("GET", "/api/test", headers, new byte[0]);
        ServiceInstance target = new ServiceInstance(
                "svc-1", instanceId, "10.0.0.1", 8080, "1.0",
                "/health", Map.of(), HealthStatus.HEALTHY);
        request.setAttribute(RoutingFilter.ATTR_TARGET_INSTANCE, target);
        return request;
    }

    // =========================================================================
    // Test doubles
    // =========================================================================

    static class NoOpPipeline extends PacketPipeline {
        NoOpPipeline() { super(new FlowCache()); }

        @Override
        public FlowAction processPacket(PacketContext ctx) {
            ctx.setAction(FlowAction.ACCEPT);
            return FlowAction.ACCEPT;
        }
    }

    static class CapturingPipeline extends PacketPipeline {
        private final AtomicReference<PacketContext> capture;
        private final FlowAction action;

        CapturingPipeline(AtomicReference<PacketContext> capture, FlowAction action) {
            super(new FlowCache());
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

    static class EmptyAttachmentRepository implements AttachmentRepository {
        @Override public Optional<Attachment> findById(String id) { return Optional.empty(); }
        @Override public void save(Attachment a) {}
        @Override public void delete(String id) {}
        @Override public List<Attachment> findBySubnetId(String id) { return List.of(); }
        @Override public List<Attachment> findByVirtualNetworkId(String id) { return List.of(); }
        @Override public List<Attachment> findBySecurityGroupId(String id) { return List.of(); }
        @Override public List<Attachment> findByWorkloadId(String workloadId) { return List.of(); }
        @Override public boolean existsByIpInSubnet(String subnetId, String ip) { return false; }
    }

    static class StubAttachmentRepository implements AttachmentRepository {
        private final List<Attachment> attachments;

        StubAttachmentRepository(List<Attachment> attachments) {
            this.attachments = attachments;
        }

        @Override public Optional<Attachment> findById(String id) { return Optional.empty(); }
        @Override public void save(Attachment a) {}
        @Override public void delete(String id) {}
        @Override public List<Attachment> findBySubnetId(String id) { return List.of(); }
        @Override public List<Attachment> findByVirtualNetworkId(String id) { return List.of(); }
        @Override public List<Attachment> findBySecurityGroupId(String id) { return List.of(); }
        @Override public List<Attachment> findByWorkloadId(String workloadId) { return attachments; }
        @Override public boolean existsByIpInSubnet(String subnetId, String ip) { return false; }
    }

    static class ChainTracker implements GatewayFilter {
        private final AtomicBoolean called;

        ChainTracker(AtomicBoolean called) {
            this.called = called;
        }

        @Override
        public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
                throws GatewayException {
            called.set(true);
        }

        @Override
        public int getOrder() {
            return Integer.MAX_VALUE;
        }
    }
}
