package com.mycloud.vpc.data;

import com.mycloud.vpc.control.MappingEntry;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.intent.NextHopType;

import java.util.Optional;

/**
 * Final handler in the PacketPipeline.
 * Resolves the destination attachment via MappingService and makes the forwarding decision.
 *
 * <ul>
 *   <li>For LOCAL next-hop (or no resolved next-hop): resolves destination IP in the same VNI.
 *       Rejects if the destination is unknown.</li>
 *   <li>For GATEWAY/PEERING: accepts — external forwarding is out of scope for this module.</li>
 * </ul>
 *
 * <p>Requirements: 7.4, 7.5
 */
public class ForwardingHandler extends AbstractPipelineHandler {

    private final MappingService mappingService;

    public ForwardingHandler(MappingService mappingService) {
        this.mappingService = mappingService;
    }

    @Override
    public String name() {
        return "ForwardingHandler";
    }

    @Override
    public boolean handle(PacketContext ctx) {
        if (ctx.getNetworkContext() == null) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("ForwardingHandler: missing NetworkContext");
            return false;
        }

        // For LOCAL next-hop (or unresolved), resolve destination via MappingService
        if (ctx.getResolvedNextHop() == null ||
                ctx.getResolvedNextHop().type() == NextHopType.LOCAL) {

            int vni = ctx.getNetworkContext().vni();
            Optional<MappingEntry> mapping = mappingService.resolve(vni, ctx.getDestinationIp());

            if (mapping.isEmpty()) {
                ctx.setAction(FlowAction.REJECT);
                ctx.setRejectionReason("Unknown destination: " + ctx.getDestinationIp()
                        + " in VNI " + vni);
                return false;
            }

            ctx.setDestinationAttachmentId(mapping.get().privateIp());
        }

        // For GATEWAY/PEERING: accept — external forwarding is out of scope
        ctx.setAction(FlowAction.ACCEPT);
        return true;
    }
}
