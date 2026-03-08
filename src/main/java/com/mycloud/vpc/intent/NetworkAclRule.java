package com.mycloud.vpc.intent;

/**
 * Numbered NetworkAcl rule evaluated in ascending {@code ruleNumber} order.
 *
 * <p>Requirements: 6.1
 */
public record NetworkAclRule(
        int ruleNumber,
        RuleDirection direction,
        String protocol,
        int portRangeStart,
        int portRangeEnd,
        CidrBlock cidrBlock,
        RuleAction action
) {}
