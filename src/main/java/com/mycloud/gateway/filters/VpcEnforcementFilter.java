package com.mycloud.gateway.filters;

import com.mycloud.discovery.ServiceInstance;
import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.PacketContext;
import com.mycloud.vpc.data.PacketPipeline;
import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.repository.AttachmentRepository;

import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * GatewayFilter that enforces VPC policies (Security Groups, NACLs) on north-south traffic.
 *
 * <p>Executes after {@link RoutingFilter} (order 40) and before the actual forwarding,
 * with order 45. Constructs a {@link PacketContext} from HTTP headers and submits it to
 * the {@link PacketPipeline}. Accepted requests are forwarded via {@code chain.doFilter()};
 * rejected requests receive HTTP 403.
 *
 * <p>Fail-open: if the {@link AttachmentRepository} is unavailable or the target instance
 * has no Attachment, the filter passes through without enforcement.
 *
 * <p>Fail-closed: if the {@link PacketPipeline} throws an exception, the filter returns
 * HTTP 500 without calling the chain.
 *
 * <p>Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.8, 5.9, 7.1, 7.3, 8.1, 8.3
 */
public final class VpcEnforcementFilter implements GatewayFilter {

    static final int ORDER = 45;

    private static final String METRIC_PROCESSED = "vpc.enforcement.gateway.processed";
    private static final String METRIC_REJECTED = "vpc.enforcement.gateway.rejected";
    private static final String HEADER_FORWARDED_FOR = "X-Forwarded-For";
    private static final String HEADER_HOST = "Host";
    private static final String DEFAULT_SOURCE_IP = "0.0.0.0";
    private static final int DEFAULT_PORT = 80;
    private static final String PROTOCOL = "TCP";

    private static final Logger log = Logger.getLogger(VpcEnforcementFilter.class.getName());

    private final PacketPipeline packetPipeline;
    private final AttachmentRepository attachmentRepository;
    private final FlowLogger flowLogger;
    private final MetricsCollector metricsCollector;

    public VpcEnforcementFilter(
            PacketPipeline packetPipeline,
            AttachmentRepository attachmentRepository,
            FlowLogger flowLogger,
            MetricsCollector metricsCollector) {
        this.packetPipeline = Objects.requireNonNull(packetPipeline, "packetPipeline must not be null");
        this.attachmentRepository = Objects.requireNonNull(attachmentRepository, "attachmentRepository must not be null");
        this.flowLogger = Objects.requireNonNull(flowLogger, "flowLogger must not be null");
        this.metricsCollector = Objects.requireNonNull(metricsCollector, "metricsCollector must not be null");
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    @Override
    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
            throws GatewayException {
        metricsCollector.recordRequest(METRIC_PROCESSED);

        // Req 5.7: passthrough when routing.targetInstance is absent
        ServiceInstance target = (ServiceInstance) request.getAttribute(RoutingFilter.ATTR_TARGET_INSTANCE);
        if (target == null) {
            chain.doFilter(request, response);
            return;
        }

        // Req 5.3 + 5.8 + 8.3: fetch Attachment; fail-open on missing or repository error
        Attachment attachment;
        try {
            List<Attachment> attachments = attachmentRepository.findByWorkloadId(target.instanceId());
            if (attachments.isEmpty()) {
                log.warning("No Attachment found for instance " + target.instanceId() + "; passing through (fail-open)");
                chain.doFilter(request, response);
                return;
            }
            attachment = attachments.get(0);
        } catch (Exception e) {
            log.warning("AttachmentRepository unavailable for instance " + target.instanceId()
                    + "; passing through (fail-open): " + e.getMessage());
            chain.doFilter(request, response);
            return;
        }

        // Req 5.4 + 5.9: extract sourceIp and destinationPort from HTTP headers
        String sourceIp = extractSourceIp(request);
        int destinationPort = extractDestinationPort(request);

        // Build PacketContext
        PacketContext ctx = new PacketContext(
                sourceIp,
                attachment.privateIpAddress(),
                PROTOCOL,
                0,
                destinationPort);
        ctx.setSourceAttachmentId(attachment.attachmentId());

        // Req 8.1: fail-closed on pipeline exception
        FlowAction action;
        try {
            action = packetPipeline.processPacket(ctx);
        } catch (Exception e) {
            log.severe("PacketPipeline threw exception for instance " + target.instanceId()
                    + ": " + e.getMessage());
            response.setStatusCode(500);
            response.setBody("Internal enforcement error");
            return;
        }

        if (action == FlowAction.ACCEPT) {
            // Req 5.5
            chain.doFilter(request, response);
        } else {
            // Req 5.6 + 7.1 + 7.3
            logRejection(ctx);
            metricsCollector.recordRequest(METRIC_REJECTED);
            response.setStatusCode(403);
            response.setBody("VPC policy denied");
        }
    }

    // ── private helpers ───────────────────────────────────────────────────────

    /** Extracts sourceIp from X-Forwarded-For header, or returns "0.0.0.0" if absent. */
    private String extractSourceIp(GatewayRequest request) {
        String xff = request.getHeader(HEADER_FORWARDED_FOR);
        if (xff == null || xff.isBlank()) {
            return DEFAULT_SOURCE_IP;
        }
        // X-Forwarded-For may contain a comma-separated list; take the first entry
        int commaIdx = xff.indexOf(',');
        return commaIdx >= 0 ? xff.substring(0, commaIdx).trim() : xff.trim();
    }

    /** Extracts destinationPort from Host header (after ':'), or returns 80 if absent/unparseable. */
    private int extractDestinationPort(GatewayRequest request) {
        String host = request.getHeader(HEADER_HOST);
        if (host == null || host.isBlank()) {
            return DEFAULT_PORT;
        }
        int colonIdx = host.lastIndexOf(':');
        if (colonIdx < 0) {
            return DEFAULT_PORT;
        }
        try {
            return Integer.parseInt(host.substring(colonIdx + 1).trim());
        } catch (NumberFormatException e) {
            return DEFAULT_PORT;
        }
    }

    /** Logs a rejection event via FlowLogger. */
    private void logRejection(PacketContext ctx) {
        FlowLogRecord record = new FlowLogRecord(
                null,
                ctx.getSourceIp(),
                ctx.getDestinationIp(),
                ctx.getProtocol(),
                ctx.getSourcePort(),
                ctx.getDestinationPort(),
                FlowAction.REJECT,
                1L,
                0L,
                System.currentTimeMillis());
        flowLogger.log(record);
    }
}
