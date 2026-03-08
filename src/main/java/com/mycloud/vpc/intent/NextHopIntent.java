package com.mycloud.vpc.intent;

/**
 * Logical destination of a route, decoupled from concrete transport.
 *
 * <p>{@code targetId} is nullable for {@link NextHopType#LOCAL} and
 * {@link NextHopType#BLACKHOLE} types.
 *
 * <p>Requirements: 4.1
 */
public record NextHopIntent(NextHopType type, String targetId) {}
