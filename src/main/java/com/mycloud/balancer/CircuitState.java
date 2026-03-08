package com.mycloud.balancer;

/**
 * Represents the possible states of a {@link CircuitBreaker}.
 *
 * <p>State transitions:
 * <ul>
 *   <li>CLOSED → OPEN: failure count reaches the configured threshold</li>
 *   <li>OPEN → HALF_OPEN: recovery timeout elapses since last failure</li>
 *   <li>HALF_OPEN → CLOSED: a test request succeeds</li>
 *   <li>HALF_OPEN → OPEN: a test request fails</li>
 * </ul>
 *
 * <p>Requirements: 7.7, 7.8, 7.9, 7.10, 7.11, 14.4
 */
public enum CircuitState {

    /**
     * Normal operation — requests are forwarded to the instance.
     */
    CLOSED,

    /**
     * Instance is considered unhealthy — requests are blocked.
     * Transitions to HALF_OPEN after the recovery timeout expires.
     */
    OPEN,

    /**
     * Probe state — a single test request is allowed through.
     * Transitions to CLOSED on success or back to OPEN on failure.
     */
    HALF_OPEN
}
