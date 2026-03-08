package com.mycloud.vpc.intent;

/**
 * Composite key (VNI + attachmentId) that uniquely identifies the logical domain of a flow.
 * All forwarding and policy decisions are scoped to a NetworkContext.
 *
 * <p>Requirements: 4.1
 */
public record NetworkContext(int vni, String attachmentId) {}
