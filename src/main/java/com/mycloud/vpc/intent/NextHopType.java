package com.mycloud.vpc.intent;

/**
 * Defines the logical destination type for a route entry in a RouteDomain.
 * Decouples the routing intent from the concrete transport mechanism.
 *
 * <ul>
 *   <li>{@link #LOCAL} — intra-VPC traffic within the same VirtualNetwork</li>
 *   <li>{@link #GATEWAY} — egress to an external network via a gateway</li>
 *   <li>{@link #PEERING} — inter-VPC traffic to a peered VirtualNetwork</li>
 *   <li>{@link #BLACKHOLE} — explicit discard; packets are silently dropped</li>
 * </ul>
 *
 * @see com.mycloud.vpc.intent.NextHopIntent
 */
public enum NextHopType {

    /** Intra-VPC forwarding; destination is reachable within the same VirtualNetwork. */
    LOCAL,

    /** Egress forwarding; destination is reached via an external gateway. */
    GATEWAY,

    /** Inter-VPC forwarding; destination is in a peered VirtualNetwork. */
    PEERING,

    /** Explicit blackhole; packets matching this route are silently discarded. */
    BLACKHOLE
}
