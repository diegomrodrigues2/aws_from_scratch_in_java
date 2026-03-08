package com.mycloud.vpc.data;

import com.mycloud.vpc.control.CompiledAttachmentState;
import com.mycloud.vpc.intent.NetworkAclRule;
import com.mycloud.vpc.intent.RuleAction;
import com.mycloud.vpc.repository.CompiledStateRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Evaluates Network ACL rules (stateless) for packets crossing subnet boundaries.
 *
 * <p>Rules are evaluated in ascending {@code ruleNumber} order; first match wins.
 * If no rule matches, the packet is implicitly denied (stateless default-deny).
 *
 * <p>Requirements: 6.2, 6.3, 6.6, 9.5
 */
public class NetworkAclHandler extends AbstractPipelineHandler {

    private final CompiledStateRepository compiledStateRepo;

    public NetworkAclHandler(CompiledStateRepository compiledStateRepo) {
        this.compiledStateRepo = compiledStateRepo;
    }

    @Override
    public String name() {
        return "NetworkAclHandler";
    }

    @Override
    public boolean handle(PacketContext ctx) {
        if (ctx.getNetworkContext() == null || ctx.getSourceAttachmentId() == null) {
            ctx.setAction(FlowAction.REJECT);
            ctx.setRejectionReason("NetworkAclHandler: missing NetworkContext or sourceAttachmentId");
            return false;
        }

        Optional<CompiledAttachmentState> stateOpt =
                compiledStateRepo.findByAttachmentId(ctx.getSourceAttachmentId());

        if (stateOpt.isEmpty()) {
            // No compiled state — fail open for uncompiled attachments
            PipelineHandler next = getNext();
            return next == null || next.handle(ctx);
        }

        List<NetworkAclRule> sortedRules = stateOpt.get().orderedNaclRules().stream()
                .sorted(Comparator.comparingInt(NetworkAclRule::ruleNumber))
                .toList();

        for (NetworkAclRule rule : sortedRules) {
            if (matchesRule(rule, ctx)) {
                if (rule.action() == RuleAction.DENY) {
                    ctx.setAction(FlowAction.REJECT);
                    ctx.setRejectionReason("NetworkAcl DENY rule " + rule.ruleNumber());
                    return false;
                }
                // ALLOW — continue to next handler
                PipelineHandler next = getNext();
                return next == null || next.handle(ctx);
            }
        }

        // No rule matched — implicit deny (stateless)
        ctx.setAction(FlowAction.REJECT);
        ctx.setRejectionReason("NetworkAcl implicit deny (no matching rule)");
        return false;
    }

    private boolean matchesRule(NetworkAclRule rule, PacketContext ctx) {
        // Protocol: "-1" means all protocols
        if (!"-1".equals(rule.protocol()) && !rule.protocol().equals(ctx.getProtocol())) {
            return false;
        }
        // Port range
        if (ctx.getDestinationPort() < rule.portRangeStart()
                || ctx.getDestinationPort() > rule.portRangeEnd()) {
            return false;
        }
        // CIDR: check if source IP falls within the rule's CIDR block
        try {
            int srcIpInt = ipToInt(ctx.getSourceIp());
            return rule.cidrBlock().containsIp(srcIpInt);
        } catch (Exception e) {
            return false;
        }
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
