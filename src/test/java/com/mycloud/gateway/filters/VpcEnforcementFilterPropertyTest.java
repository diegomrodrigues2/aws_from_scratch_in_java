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
import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.PacketContext;
import com.mycloud.vpc.data.PacketPipeline;
import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.repository.AttachmentRepository;
import net.jqwik.api.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Property-based tests for {@link VpcEnforcementFilter}.
 *
 * <p>Feature: dataplane-traffic-enforcement
 */
class VpcEnforcementFilterPropertyTest {

    // =========================================================================
    // Property 12: VpcEnforcementFilter roteia baseado na decisão do pipeline
    // Feature: dataplane-traffic-enforcement, Property 12: VpcEnforcementFilter roteia baseado na decisão do pipeline
    // Validates: Requirements 5.5, 5.6
    // =========================================================================

    /**
     * <b>Validates: Requirements 5.5, 5.6</b>
     *
     * <p>For any request with routing.targetInstance present and Attachment found,
     * if the PacketPipeline returns ACCEPT then chain.doFilter() must be called;
     * if it returns REJECT then status must be 403 and body "VPC policy denied",
     * and chain.doFilter() must NOT be called.
     */
    @Property(tries = 100)
    void filter_routesBasedOnPipelineDecision(
            @ForAll("instanceIds") String instanceId,
            @ForAll("privateIps") String privateIp,
            @ForAll("attachmentIds") String attachmentId,
            @ForAll("flowActions") FlowAction decision) throws Exception {
        // Feature: dataplane-traffic-enforcement, Property 12: VpcEnforcementFilter roteia baseado na decisão do pipeline
        FixedActionPipeline pipeline = new FixedActionPipeline(decision);
        FlowLogger flowLogger = new FlowLogger();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());

        Attachment attachment = buildAttachment(attachmentId, privateIp, instanceId);
        AttachmentRepository attachmentRepo = new StubAttachmentRepository(List.of(attachment));

        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                pipeline, attachmentRepo, flowLogger, metricsCollector);

        GatewayRequest request = buildRequest(instanceId, Map.of());
        GatewayResponse response = new GatewayResponse();
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        FilterChain chain = new FilterChain(List.of(new ChainTracker(chainCalled)));

        filter.doFilter(request, response, chain);

        if (decision == FlowAction.ACCEPT) {
            if (!chainCalled.get()) {
                throw new AssertionError("chain.doFilter() must be called when pipeline returns ACCEPT");
            }
        } else {
            if (chainCalled.get()) {
                throw new AssertionError("chain.doFilter() must NOT be called when pipeline returns REJECT");
            }
            if (response.getStatusCode() != 403) {
                throw new AssertionError("Status must be 403 on REJECT, was: " + response.getStatusCode());
            }
            String body = new String(response.getBody(), java.nio.charset.StandardCharsets.UTF_8);
            if (!"VPC policy denied".equals(body)) {
                throw new AssertionError("Body must be 'VPC policy denied' on REJECT, was: " + body);
            }
        }
    }

    // =========================================================================
    // Property 13: VpcEnforcementFilter constrói PacketContext correto a partir de HTTP
    // Feature: dataplane-traffic-enforcement, Property 13: VpcEnforcementFilter constrói PacketContext correto a partir de HTTP
    // Validates: Requirements 5.4, 5.9
    // =========================================================================

    /**
     * <b>Validates: Requirements 5.4, 5.9</b>
     *
     * <p>For any HTTP request with varied headers (with/without X-Forwarded-For,
     * with/without port in Host), the PacketContext must have the correct fields
     * per the extraction rules.
     */
    @Property(tries = 100)
    void filter_buildsCorrectPacketContext(
            @ForAll("instanceIds") String instanceId,
            @ForAll("privateIps") String privateIp,
            @ForAll("attachmentIds") String attachmentId,
            @ForAll("optionalSourceIps") String xForwardedFor,
            @ForAll("hostHeaders") String hostHeader) throws Exception {
        // Feature: dataplane-traffic-enforcement, Property 13: VpcEnforcementFilter constrói PacketContext correto a partir de HTTP
        AtomicReference<PacketContext> capturedCtx = new AtomicReference<>();
        CapturingPipeline pipeline = new CapturingPipeline(capturedCtx, FlowAction.ACCEPT);
        FlowLogger flowLogger = new FlowLogger();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());

        Attachment attachment = buildAttachment(attachmentId, privateIp, instanceId);
        AttachmentRepository attachmentRepo = new StubAttachmentRepository(List.of(attachment));

        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                pipeline, attachmentRepo, flowLogger, metricsCollector);

        Map<String, String> headers = new HashMap<>();
        if (xForwardedFor != null) {
            headers.put("X-Forwarded-For", xForwardedFor);
        }
        if (hostHeader != null) {
            headers.put("Host", hostHeader);
        }

        GatewayRequest request = buildRequest(instanceId, headers);
        GatewayResponse response = new GatewayResponse();
        FilterChain chain = new FilterChain(List.of());

        filter.doFilter(request, response, chain);

        PacketContext ctx = capturedCtx.get();
        if (ctx == null) {
            throw new AssertionError("PacketContext was not captured by the pipeline");
        }

        if (!privateIp.equals(ctx.getDestinationIp())) {
            throw new AssertionError("destinationIp must be attachment.privateIpAddress(), expected "
                    + privateIp + " but was " + ctx.getDestinationIp());
        }
        if (!"TCP".equals(ctx.getProtocol())) {
            throw new AssertionError("protocol must be TCP, was: " + ctx.getProtocol());
        }
        if (ctx.getSourcePort() != 0) {
            throw new AssertionError("sourcePort must be 0, was: " + ctx.getSourcePort());
        }

        String expectedSourceIp = extractExpectedSourceIp(xForwardedFor);
        if (!expectedSourceIp.equals(ctx.getSourceIp())) {
            throw new AssertionError("sourceIp: expected <" + expectedSourceIp + "> but was <" + ctx.getSourceIp() + ">");
        }

        int expectedPort = extractExpectedPort(hostHeader);
        if (ctx.getDestinationPort() != expectedPort) {
            throw new AssertionError("destinationPort: expected <" + expectedPort + "> but was <" + ctx.getDestinationPort() + ">");
        }
    }

    // =========================================================================
    // Property 14: VpcEnforcementFilter registra rejeição com log e métricas
    // Feature: dataplane-traffic-enforcement, Property 14: VpcEnforcementFilter registra rejeição com log e métricas
    // Validates: Requirements 7.1, 7.3
    // =========================================================================

    /**
     * <b>Validates: Requirements 7.1, 7.3</b>
     *
     * <p>When the PacketPipeline returns REJECT, the filter must log the event via
     * FlowLogger (with sourceIp, destinationIp, protocol and reason) and increment
     * the vpc.enforcement.gateway.rejected metric.
     */
    @Property(tries = 100)
    void filter_onReject_logsAndRecordsMetric(
            @ForAll("instanceIds") String instanceId,
            @ForAll("privateIps") String privateIp,
            @ForAll("attachmentIds") String attachmentId,
            @ForAll("sourceIps") String sourceIp) throws Exception {
        // Feature: dataplane-traffic-enforcement, Property 14: VpcEnforcementFilter registra rejeição com log e métricas
        FixedActionPipeline pipeline = new FixedActionPipeline(FlowAction.REJECT);
        FlowLogger flowLogger = new FlowLogger();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());

        Attachment attachment = buildAttachment(attachmentId, privateIp, instanceId);
        AttachmentRepository attachmentRepo = new StubAttachmentRepository(List.of(attachment));

        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                pipeline, attachmentRepo, flowLogger, metricsCollector);

        Map<String, String> headers = Map.of("X-Forwarded-For", sourceIp);
        GatewayRequest request = buildRequest(instanceId, headers);
        GatewayResponse response = new GatewayResponse();
        FilterChain chain = new FilterChain(List.of());

        filter.doFilter(request, response, chain);

        List<FlowLogRecord> records = flowLogger.getRecords();
        if (records.isEmpty()) {
            throw new AssertionError("FlowLogger must receive a record on REJECT");
        }

        FlowLogRecord record = records.get(0);
        if (!sourceIp.equals(record.sourceIp())) {
            throw new AssertionError("FlowLogRecord.sourceIp must be " + sourceIp + ", was: " + record.sourceIp());
        }
        if (!privateIp.equals(record.destinationIp())) {
            throw new AssertionError("FlowLogRecord.destinationIp must be " + privateIp + ", was: " + record.destinationIp());
        }
        if (!"TCP".equals(record.protocol())) {
            throw new AssertionError("FlowLogRecord.protocol must be TCP, was: " + record.protocol());
        }
        if (record.action() != FlowAction.REJECT) {
            throw new AssertionError("FlowLogRecord.action must be REJECT, was: " + record.action());
        }

        boolean rejectedMetricRecorded = metricsCollector
                .getGoldenSignals("vpc.enforcement.gateway.rejected")
                .isPresent();
        if (!rejectedMetricRecorded) {
            throw new AssertionError("MetricsCollector must record vpc.enforcement.gateway.rejected on REJECT");
        }
    }

    // =========================================================================
    // Property 16: VpcEnforcementFilter retorna 500 em exceção do pipeline
    // Feature: dataplane-traffic-enforcement, Property 16: VpcEnforcementFilter retorna 500 em exceção do pipeline
    // Validates: Requirement 8.1
    // =========================================================================

    /**
     * <b>Validates: Requirement 8.1</b>
     *
     * <p>When the PacketPipeline throws an exception, the filter must set status 500
     * and body "Internal enforcement error" without calling chain.doFilter().
     */
    @Property(tries = 100)
    void filter_onPipelineException_returns500WithoutCallingChain(
            @ForAll("instanceIds") String instanceId,
            @ForAll("privateIps") String privateIp,
            @ForAll("attachmentIds") String attachmentId,
            @ForAll("exceptionMessages") String exceptionMessage) throws Exception {
        // Feature: dataplane-traffic-enforcement, Property 16: VpcEnforcementFilter retorna 500 em exceção do pipeline
        ThrowingPipeline pipeline = new ThrowingPipeline(new RuntimeException(exceptionMessage));
        FlowLogger flowLogger = new FlowLogger();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());

        Attachment attachment = buildAttachment(attachmentId, privateIp, instanceId);
        AttachmentRepository attachmentRepo = new StubAttachmentRepository(List.of(attachment));

        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                pipeline, attachmentRepo, flowLogger, metricsCollector);

        GatewayRequest request = buildRequest(instanceId, Map.of());
        GatewayResponse response = new GatewayResponse();
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        FilterChain chain = new FilterChain(List.of(new ChainTracker(chainCalled)));

        filter.doFilter(request, response, chain);

        if (chainCalled.get()) {
            throw new AssertionError("chain.doFilter() must NOT be called when pipeline throws");
        }
        if (response.getStatusCode() != 500) {
            throw new AssertionError("Status must be 500 on pipeline exception, was: " + response.getStatusCode());
        }
        String body = new String(response.getBody(), java.nio.charset.StandardCharsets.UTF_8);
        if (!"Internal enforcement error".equals(body)) {
            throw new AssertionError("Body must be 'Internal enforcement error', was: " + body);
        }
    }

    // =========================================================================
    // Property 17: VpcEnforcementFilter fail-open quando AttachmentRepository falha
    // Feature: dataplane-traffic-enforcement, Property 17: VpcEnforcementFilter fail-open quando AttachmentRepository falha
    // Validates: Requirement 8.3
    // =========================================================================

    /**
     * <b>Validates: Requirement 8.3</b>
     *
     * <p>When the AttachmentRepository throws an exception, the filter must call
     * chain.doFilter() (fail-open) and log a warning.
     */
    @Property(tries = 100)
    void filter_onRepositoryException_failsOpenAndCallsChain(
            @ForAll("instanceIds") String instanceId,
            @ForAll("exceptionMessages") String exceptionMessage) throws Exception {
        // Feature: dataplane-traffic-enforcement, Property 17: VpcEnforcementFilter fail-open quando AttachmentRepository falha
        FixedActionPipeline pipeline = new FixedActionPipeline(FlowAction.REJECT);
        FlowLogger flowLogger = new FlowLogger();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());

        AttachmentRepository throwingRepo = new ThrowingAttachmentRepository(
                new RuntimeException(exceptionMessage));

        VpcEnforcementFilter filter = new VpcEnforcementFilter(
                pipeline, throwingRepo, flowLogger, metricsCollector);

        GatewayRequest request = buildRequest(instanceId, Map.of());
        GatewayResponse response = new GatewayResponse();
        AtomicBoolean chainCalled = new AtomicBoolean(false);
        FilterChain chain = new FilterChain(List.of(new ChainTracker(chainCalled)));

        filter.doFilter(request, response, chain);

        if (!chainCalled.get()) {
            throw new AssertionError("chain.doFilter() must be called (fail-open) when AttachmentRepository throws");
        }
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    @Provide
    Arbitrary<String> instanceIds() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(4).ofMaxLength(12)
                .map(s -> "i-" + s);
    }

    @Provide
    Arbitrary<String> attachmentIds() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(4).ofMaxLength(12)
                .map(s -> "att-" + s);
    }

    @Provide
    Arbitrary<String> privateIps() {
        return Arbitraries.integers().between(10, 10)
                .flatMap(a -> Arbitraries.integers().between(0, 255)
                        .flatMap(b -> Arbitraries.integers().between(0, 255)
                                .flatMap(c -> Arbitraries.integers().between(1, 254)
                                        .map(d -> a + "." + b + "." + c + "." + d))));
    }

    @Provide
    Arbitrary<String> sourceIps() {
        return Arbitraries.integers().between(1, 254)
                .flatMap(a -> Arbitraries.integers().between(0, 255)
                        .flatMap(b -> Arbitraries.integers().between(0, 255)
                                .flatMap(c -> Arbitraries.integers().between(1, 254)
                                        .map(d -> a + "." + b + "." + c + "." + d))));
    }

    @Provide
    Arbitrary<String> optionalSourceIps() {
        return Arbitraries.oneOf(
                Arbitraries.just(null),
                sourceIps()
        );
    }

    @Provide
    Arbitrary<String> hostHeaders() {
        return Arbitraries.oneOf(
                Arbitraries.just(null),
                Arbitraries.just("example.com"),
                Arbitraries.just("example.com:8080"),
                Arbitraries.integers().between(1, 65535).map(p -> "example.com:" + p)
        );
    }

    @Provide
    Arbitrary<FlowAction> flowActions() {
        return Arbitraries.of(FlowAction.ACCEPT, FlowAction.REJECT);
    }

    @Provide
    Arbitrary<String> exceptionMessages() {
        return Arbitraries.strings().ofMinLength(1).ofMaxLength(50);
    }

    // =========================================================================
    // Helper methods
    // =========================================================================

    private GatewayRequest buildRequest(String instanceId, Map<String, String> extraHeaders) {
        Map<String, String> headers = new HashMap<>(extraHeaders);
        GatewayRequest request = new GatewayRequest("GET", "/api/test", headers, new byte[0]);
        ServiceInstance target = new ServiceInstance(
                "svc-1", instanceId, "10.0.0.1", 8080, "1.0",
                "/health", Map.of(), HealthStatus.HEALTHY);
        request.setAttribute(RoutingFilter.ATTR_TARGET_INSTANCE, target);
        return request;
    }

    private Attachment buildAttachment(String attachmentId, String privateIp, String instanceId) {
        return new Attachment(
                attachmentId, "subnet-1", "vn-1", "us-east-1a",
                privateIp, "aa:bb:cc:dd:ee:ff", List.of("sg-1"), true,
                instanceId, System.currentTimeMillis());
    }

    private String extractExpectedSourceIp(String xForwardedFor) {
        if (xForwardedFor == null || xForwardedFor.isBlank()) {
            return "0.0.0.0";
        }
        int commaIdx = xForwardedFor.indexOf(',');
        return commaIdx >= 0 ? xForwardedFor.substring(0, commaIdx).trim() : xForwardedFor.trim();
    }

    private int extractExpectedPort(String hostHeader) {
        if (hostHeader == null || hostHeader.isBlank()) {
            return 80;
        }
        int colonIdx = hostHeader.lastIndexOf(':');
        if (colonIdx < 0) {
            return 80;
        }
        try {
            return Integer.parseInt(hostHeader.substring(colonIdx + 1).trim());
        } catch (NumberFormatException e) {
            return 80;
        }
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

    static class ThrowingPipeline extends PacketPipeline {
        private final RuntimeException exception;

        ThrowingPipeline(RuntimeException exception) {
            super(new FlowCache());
            this.exception = exception;
        }

        @Override
        public FlowAction processPacket(PacketContext ctx) {
            throw exception;
        }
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

    static class ThrowingAttachmentRepository implements AttachmentRepository {
        private final RuntimeException exception;

        ThrowingAttachmentRepository(RuntimeException exception) {
            this.exception = exception;
        }

        @Override public Optional<Attachment> findById(String id) { throw exception; }
        @Override public void save(Attachment a) { throw exception; }
        @Override public void delete(String id) { throw exception; }
        @Override public List<Attachment> findBySubnetId(String id) { throw exception; }
        @Override public List<Attachment> findByVirtualNetworkId(String id) { throw exception; }
        @Override public List<Attachment> findBySecurityGroupId(String id) { throw exception; }
        @Override public List<Attachment> findByWorkloadId(String workloadId) { throw exception; }
        @Override public boolean existsByIpInSubnet(String subnetId, String ip) { throw exception; }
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
