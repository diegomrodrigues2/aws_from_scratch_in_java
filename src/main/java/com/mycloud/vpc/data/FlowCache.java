package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.NetworkContext;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Fast-path flow cache indexed by 5-tuple + NetworkContext.
 * Avoids full pipeline re-evaluation for subsequent packets of the same flow.
 *
 * <p>Requirements: 9.8, 9.9
 */
public class FlowCache {

    private final ConcurrentHashMap<String, FlowContext> cache = new ConcurrentHashMap<>();

    /** Stores a flow decision in the cache. */
    public void put(FlowContext flowContext) {
        cache.put(key(flowContext.networkContext(), flowContext.sourceIp(),
            flowContext.destinationIp(), flowContext.protocol(),
            flowContext.sourcePort(), flowContext.destinationPort()), flowContext);
    }

    /** Looks up a cached flow decision. Returns empty if not cached. */
    public Optional<FlowContext> get(PacketContext ctx) {
        if (ctx.getNetworkContext() == null) return Optional.empty();
        return Optional.ofNullable(cache.get(key(ctx.getNetworkContext(),
            ctx.getSourceIp(), ctx.getDestinationIp(), ctx.getProtocol(),
            ctx.getSourcePort(), ctx.getDestinationPort())));
    }

    /** Removes a cached flow. */
    public void invalidate(PacketContext ctx) {
        if (ctx.getNetworkContext() != null) {
            cache.remove(key(ctx.getNetworkContext(), ctx.getSourceIp(), ctx.getDestinationIp(),
                ctx.getProtocol(), ctx.getSourcePort(), ctx.getDestinationPort()));
        }
    }

    /** Returns the number of cached flows. */
    public int size() {
        return cache.size();
    }

    private static String key(NetworkContext ctx, String srcIp, String dstIp,
                               String proto, int srcPort, int dstPort) {
        return ctx.vni() + ":" + ctx.attachmentId() + ":" + srcIp + ":" + dstIp
            + ":" + proto + ":" + srcPort + ":" + dstPort;
    }
}
