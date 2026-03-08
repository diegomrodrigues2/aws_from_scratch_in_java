package com.mycloud.vpc.intent;

/**
 * Individual route entry: destination CIDR → {@link NextHopIntent}.
 *
 * <p>Requirements: 4.1
 */
public record RouteEntry(CidrBlock destinationCidr, NextHopIntent nextHop) {}
