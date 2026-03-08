package com.mycloud.vpc.data;

import com.mycloud.observability.MetricsCollector;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Chain of Responsibility pipeline for packet processing.
 * Chains handlers: Classification → NACL → Routing → SG → Forwarding.
 * Supports adding/removing handlers without modifying existing ones (OCP).
 * Integrates FlowContext cache for fast-path processing.
 *
 * <p>Requirements: 9.1, 9.6, 9.7, 9.8, 9.9, 11.4
 */
public class PacketPipeline {

    private static final String METRIC_PROCESSED = "vpc.pipeline.packets.processed";
    private static final String METRIC_REJECTED   = "vpc.pipeline.packets.rejected";
    private static final String METRIC_CACHE_HITS = "vpc.pipeline.cache.hits";
    private static final String METRIC_LATENCY    = "vpc.pipeline.latency.ms";

    private final List<PipelineHandler> handlers = new ArrayList<>();
    private final FlowCache flowCache;
    private FlowLogger flowLogger;
    private MetricsCollector metricsCollector;

    // Counters used to compute cache-hit rate for saturation metric
    private final AtomicLong totalPackets = new AtomicLong(0);
    private final AtomicLong cacheHits    = new AtomicLong(0);

    public PacketPipeline(FlowCache flowCache) {
        this.flowCache = flowCache;
    }

    /** Sets an optional FlowLogger; pass {@code null} to disable flow logging. */
    public void setFlowLogger(FlowLogger flowLogger) {
        this.flowLogger = flowLogger;
    }

    /** Sets an optional MetricsCollector; pass {@code null} to disable metrics. */
    public void setMetricsCollector(MetricsCollector metricsCollector) {
        this.metricsCollector = metricsCollector;
    }

    /** Adds a handler to the end of the chain and rebuilds the chain. */
    public void addHandler(PipelineHandler handler) {
        handlers.add(handler);
        rebuildChain();
    }

    /** Removes a handler by name and rebuilds the chain. */
    public void removeHandler(String handlerName) {
        handlers.removeIf(h -> h.name().equals(handlerName));
        rebuildChain();
    }

    /**
     * Processes a packet through the pipeline.
     *
     * <p>First checks the FlowCache for a fast-path hit (Req 9.8, 9.9).
     * On cache miss, runs the full pipeline and caches the result on success (Req 9.6).
     * Stops processing immediately if any handler rejects the packet (Req 9.6).
     * Emits a {@link FlowLogRecord} when flow logging is enabled for the source attachment (Req 11.3).
     * Records metrics via MetricsCollector when configured (Req 11.4).
     */
    public FlowAction processPacket(PacketContext ctx) {
        long startMs = System.currentTimeMillis();

        // Fast-path: check flow cache (requires NetworkContext set by ClassificationHandler)
        Optional<FlowContext> cached = flowCache.get(ctx);
        if (cached.isPresent()) {
            FlowContext fc = cached.get();
            ctx.setAction(fc.action());
            if (fc.resolvedNextHop() != null) {
                ctx.setResolvedNextHop(fc.resolvedNextHop());
            }
            FlowAction result = fc.action();
            emitFlowLog(ctx, result);
            recordMetrics(result, startMs, true);
            return result;
        }

        // Slow-path: run full pipeline
        if (handlers.isEmpty()) {
            ctx.setAction(FlowAction.ACCEPT);
            emitFlowLog(ctx, FlowAction.ACCEPT);
            recordMetrics(FlowAction.ACCEPT, startMs, false);
            return FlowAction.ACCEPT;
        }

        handlers.get(0).handle(ctx);
        FlowAction result = ctx.getAction();

        // Cache the result once NetworkContext is available (set by ClassificationHandler)
        if (ctx.getNetworkContext() != null) {
            long now = System.currentTimeMillis();
            FlowContext flowContext = new FlowContext(
                ctx.getSourceIp(), ctx.getDestinationIp(), ctx.getProtocol(),
                ctx.getSourcePort(), ctx.getDestinationPort(),
                ctx.getNetworkContext(), result, ctx.getResolvedNextHop(), now, now);
            flowCache.put(flowContext);
        }

        emitFlowLog(ctx, result);
        recordMetrics(result, startMs, false);
        return result;
    }

    /**
     * Records pipeline metrics for a processed packet.
     * Tracks: packets processed, packets rejected, pipeline latency, and cache hit rate.
     * Requirements: 11.4
     */
    private void recordMetrics(FlowAction result, long startMs, boolean cacheHit) {
        long total = totalPackets.incrementAndGet();
        if (cacheHit) {
            cacheHits.incrementAndGet();
        }

        if (metricsCollector == null) {
            return;
        }

        metricsCollector.recordRequest(METRIC_PROCESSED);

        if (result == FlowAction.REJECT) {
            metricsCollector.recordRequest(METRIC_REJECTED);
        }

        if (cacheHit) {
            metricsCollector.recordRequest(METRIC_CACHE_HITS);
        }

        double latencyMs = System.currentTimeMillis() - startMs;
        metricsCollector.recordLatency(METRIC_LATENCY, latencyMs);

        // Cache hit rate as saturation (0.0–1.0)
        double hitRate = total > 0 ? (double) cacheHits.get() / total : 0.0;
        metricsCollector.recordSaturation(METRIC_CACHE_HITS, hitRate);
    }

    /**
     * Emits a {@link FlowLogRecord} if flow logging is enabled for the source attachment.
     * Requirements: 11.3
     */
    private void emitFlowLog(PacketContext ctx, FlowAction result) {
        if (flowLogger != null
                && ctx.getNetworkContext() != null
                && ctx.getSourceAttachmentId() != null
                && flowLogger.isEnabledForAttachment(ctx.getSourceAttachmentId())) {
            FlowLogRecord record = new FlowLogRecord(
                ctx.getNetworkContext(),
                ctx.getSourceIp(),
                ctx.getDestinationIp(),
                ctx.getProtocol(),
                ctx.getSourcePort(),
                ctx.getDestinationPort(),
                result,
                1L,   // packetCount = 1 per packet
                0L,   // byteCount = 0 (not tracked at this level)
                System.currentTimeMillis()
            );
            flowLogger.log(record);
        }
    }

    /** Rebuilds the handler chain by linking each handler to the next. */
    private void rebuildChain() {
        for (int i = 0; i < handlers.size() - 1; i++) {
            handlers.get(i).setNext(handlers.get(i + 1));
        }
        if (!handlers.isEmpty()) {
            handlers.get(handlers.size() - 1).setNext(null);
        }
    }

    /** Returns the number of handlers in the pipeline. */
    public int handlerCount() {
        return handlers.size();
    }
}
