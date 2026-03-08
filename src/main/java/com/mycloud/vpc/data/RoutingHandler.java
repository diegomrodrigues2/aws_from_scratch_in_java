package com.mycloud.vpc.data;

import com.mycloud.vpc.control.CompiledAttachmentState;
import com.mycloud.vpc.control.CompiledRouteTable;
import com.mycloud.vpc.intent.NextHopIntent;
import com.mycloud.vpc.intent.NextHopType;
import com.mycloud.vpc.intent.RouteEntry;
import com.mycloud.vpc.repository.CompiledStateRepository;

import java.util.Optional;

/**
 * Performs LPM routing using the compiled route table.
 * Rejects packets with BLACKHOLE next-hop or no matching route.
 *
 * <p>Requirements: 4.2, 9.3
 */
public class RoutingHandler extends AbstractPipelineHandler {

    private final CompiledStateRepository compiledStateRepo;

    public RoutingHandler(CompiledStateRepository compiledStateRepo) {
        this.compiledStateRepo = compiledStateRepo;
    }

    @Override
    public String name() {
        return "RoutingHandler";
    }

    @Override
    public boolean handle(PacketContext ctx) {
        if (ctx.getSourceAttachmentId() == null) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("RoutingHandler: missing sourceAttachmentId");
            return false;
        }

        Optional<CompiledAttachmentState> stateOpt =
                compiledStateRepo.findByAttachmentId(ctx.getSourceAttachmentId());

        if (stateOpt.isEmpty()) {
            // No compiled state — fail open for uncompiled attachments
            PipelineHandler next = getNext();
            return next == null || next.handle(ctx);
        }

        CompiledRouteTable routeTable = stateOpt.get().routeTable();
        int destIpInt = ipToInt(ctx.getDestinationIp());
        Optional<RouteEntry> routeOpt = routeTable.longestPrefixMatch(destIpInt);

        if (routeOpt.isEmpty()) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("No route to destination: " + ctx.getDestinationIp());
            return false;
        }

        NextHopIntent nextHop = routeOpt.get().nextHop();
        if (nextHop.type() == NextHopType.BLACKHOLE) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("BLACKHOLE route for destination: " + ctx.getDestinationIp());
            return false;
        }

        ctx.setResolvedNextHop(nextHop);

        PipelineHandler next = getNext();
        return next == null || next.handle(ctx);
    }

    /** Converts a dotted-decimal IPv4 string to a 32-bit integer. */
    private static int ipToInt(String ip) {
        String[] parts = ip.split("\\.");
        int result = 0;
        for (String part : parts) {
            result = (result << 8) | Integer.parseInt(part);
        }
        return result;
    }
}
