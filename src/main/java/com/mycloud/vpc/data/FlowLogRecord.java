package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.NetworkContext;

/**
 * Immutable flow log record for auditing and diagnostics.
 *
 * <p>Captures the full 5-tuple, the forwarding decision, traffic counters, and the
 * {@link NetworkContext} (VNI + attachmentId) that scopes the flow to a specific tenant domain.
 *
 * <p>Requirements: 11.1, 11.2, 11.3
 */
public record FlowLogRecord(
    NetworkContext networkContext,
    String sourceIp,
    String destinationIp,
    String protocol,
    int sourcePort,
    int destinationPort,
    FlowAction action,
    long packetCount,
    long byteCount,
    long timestamp
) {}
