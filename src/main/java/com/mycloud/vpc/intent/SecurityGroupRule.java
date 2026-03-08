package com.mycloud.vpc.intent;

/**
 * Individual SecurityGroup rule for ingress or egress traffic.
 *
 * <p>Requirements: 5.1
 */
public record SecurityGroupRule(
        String ruleId,
        String protocol,        // "tcp", "udp", "icmp", "-1" (all)
        int portRangeStart,
        int portRangeEnd,
        CidrBlock cidrBlock,
        RuleAction action
) {}
