package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.vpc.intent.NextHopIntent;

/**
 * Immutable cached flow decision for fast-path processing.
 * Indexed by 5-tuple + NetworkContext.
 *
 * <p>Requirements: 9.8, 9.9
 */
public record FlowContext(
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    NetworkContext networkContext,
    FlowAction action,
    NextHopIntent resolvedNextHop,
    long createdAt,
    long lastUsedAt
) {}
