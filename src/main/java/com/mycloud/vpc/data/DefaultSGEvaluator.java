package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.RuleAction;
import com.mycloud.vpc.intent.SecurityGroupRule;
import java.util.List;

/**
 * Default SecurityGroup evaluator implementing the Strategy interface.
 *
 * <p>Evaluation semantics:
 * <ul>
 *   <li>Stateful: ConntrackTable is checked first — return traffic for established flows is always allowed.</li>
 *   <li>Union (OR for ALLOW): any matching ALLOW rule permits the packet.</li>
 *   <li>ConntrackEntry is created for every newly allowed flow.</li>
 *   <li>Implicit deny: if no rule matches and no conntrack entry exists, the packet is rejected.</li>
 * </ul>
 *
 * <p>Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7
 */
public class DefaultSGEvaluator implements SecurityGroupEvaluator {

    @Override
    public FlowAction evaluate(PacketContext ctx, List<SecurityGroupRule> rules, ConntrackTable conntrack) {
        // Stateful: return traffic for established flows is always allowed
        if (conntrack.hasReverseFlow(ctx)) {
            return FlowAction.ACCEPT;
        }

        // Evaluate rules as union (OR for ALLOW) — first matching ALLOW wins
        for (SecurityGroupRule rule : rules) {
            if (rule.action() == RuleAction.ALLOW && matchesRule(rule, ctx)) {
                trackNewFlow(ctx, conntrack);
                return FlowAction.ACCEPT;
            }
        }

        // Implicit deny
        return FlowAction.REJECT;
    }

    private void trackNewFlow(PacketContext ctx, ConntrackTable conntrack) {
        if (ctx.getNetworkContext() == null) {
            return;
        }
        long now = System.currentTimeMillis();
        ConntrackEntry entry = new ConntrackEntry(
            ctx.getSourceIp(),
            ctx.getDestinationIp(),
            ctx.getProtocol(),
            ctx.getSourcePort(),
            ctx.getDestinationPort(),
            ctx.getNetworkContext(),
            now,
            now
        );
        conntrack.track(entry);
    }

    private boolean matchesRule(SecurityGroupRule rule, PacketContext ctx) {
        // Protocol: "-1" means all protocols
        if (!"-1".equals(rule.protocol()) && !rule.protocol().equals(ctx.getProtocol())) {
            return false;
        }
        // Destination port must fall within the rule's port range
        if (ctx.getDestinationPort() < rule.portRangeStart()
                || ctx.getDestinationPort() > rule.portRangeEnd()) {
            return false;
        }
        // Source IP must be contained in the rule's CIDR block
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
