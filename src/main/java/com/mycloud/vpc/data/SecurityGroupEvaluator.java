package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.SecurityGroupRule;
import java.util.List;

/**
 * Strategy (GoF) for evaluating SecurityGroup rules.
 * Allows swapping the evaluation algorithm without changing SecurityGroupHandler.
 *
 * <p>Requirements: 5.7, 9.4
 */
public interface SecurityGroupEvaluator {

    /**
     * Evaluates if the packet is permitted by the given rules.
     * Considers ConntrackTable for stateful return traffic.
     *
     * @return ACCEPT if permitted, REJECT if denied
     */
    FlowAction evaluate(PacketContext ctx, List<SecurityGroupRule> rules, ConntrackTable conntrack);
}
