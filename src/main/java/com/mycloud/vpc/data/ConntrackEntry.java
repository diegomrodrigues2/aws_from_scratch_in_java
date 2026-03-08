package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.NetworkContext;

/**
 * Immutable connection tracking entry for stateful SecurityGroup enforcement.
 * Tracks established flows to allow return traffic.
 *
 * <p>Requirements: 5.2, 5.4
 */
public record ConntrackEntry(
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    NetworkContext networkContext,
    long createdAt,
    long lastSeenAt
) {}
