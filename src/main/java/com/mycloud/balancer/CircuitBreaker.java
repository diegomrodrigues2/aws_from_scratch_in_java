package com.mycloud.balancer;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Circuit breaker that protects a single destination instance from cascading failures.
 *
 * <p>Implements the State Pattern: behaviour changes based on the current {@link CircuitState}.
 *
 * <h3>State transitions</h3>
 * <ul>
 *   <li>CLOSED → OPEN: {@link #recordFailure()} is called and the failure count reaches
 *       {@code failureThreshold}.</li>
 *   <li>OPEN → HALF_OPEN: {@link #allowRequest()} is called after {@code recoveryTimeoutMs}
 *       has elapsed since the last failure.</li>
 *   <li>HALF_OPEN → CLOSED: {@link #recordSuccess()} is called.</li>
 *   <li>HALF_OPEN → OPEN: {@link #recordFailure()} is called.</li>
 * </ul>
 *
 * <p>All public methods are thread-safe.
 *
 * <p>Requirements: 7.7, 7.8, 7.9, 7.10, 7.11, 14.4
 */
public class CircuitBreaker {

    private volatile CircuitState state;
    private final int failureThreshold;
    private final long recoveryTimeoutMs;
    private final AtomicInteger failureCount;
    private volatile long lastFailureTime;

    /**
     * Creates a new {@code CircuitBreaker} starting in the {@link CircuitState#CLOSED} state.
     *
     * @param failureThreshold  number of consecutive failures required to open the circuit
     * @param recoveryTimeoutMs milliseconds to wait in OPEN state before probing (HALF_OPEN)
     */
    public CircuitBreaker(int failureThreshold, long recoveryTimeoutMs) {
        if (failureThreshold <= 0) {
            throw new IllegalArgumentException("failureThreshold must be positive");
        }
        if (recoveryTimeoutMs < 0) {
            throw new IllegalArgumentException("recoveryTimeoutMs must be non-negative");
        }
        this.failureThreshold = failureThreshold;
        this.recoveryTimeoutMs = recoveryTimeoutMs;
        this.failureCount = new AtomicInteger(0);
        this.state = CircuitState.CLOSED;
        this.lastFailureTime = 0L;
    }

    /**
     * Returns {@code true} when the circuit allows the request to proceed.
     *
     * <ul>
     *   <li>CLOSED: always allows.</li>
     *   <li>OPEN: allows only after the recovery timeout has elapsed, transitioning to
     *       HALF_OPEN.</li>
     *   <li>HALF_OPEN: allows (the single probe request).</li>
     * </ul>
     *
     * @return {@code true} if the request should be forwarded; {@code false} if it should
     *         be rejected
     */
    public boolean allowRequest() {
        if (state == CircuitState.CLOSED) {
            return true;
        }
        if (state == CircuitState.OPEN && recoveryTimeoutElapsed()) {
            transitionTo(CircuitState.HALF_OPEN);
            return true;
        }
        return state == CircuitState.HALF_OPEN;
    }

    /**
     * Records a successful response from the destination instance.
     *
     * <p>When in HALF_OPEN state, transitions to CLOSED and resets the failure counter.
     */
    public void recordSuccess() {
        if (state == CircuitState.HALF_OPEN) {
            failureCount.set(0);
            transitionTo(CircuitState.CLOSED);
        }
    }

    /**
     * Records a failed response from the destination instance.
     *
     * <ul>
     *   <li>CLOSED: increments the failure counter; opens the circuit when the threshold is
     *       reached.</li>
     *   <li>HALF_OPEN: immediately returns to OPEN and restarts the recovery timer.</li>
     * </ul>
     */
    public void recordFailure() {
        lastFailureTime = System.currentTimeMillis();
        if (state == CircuitState.HALF_OPEN) {
            transitionTo(CircuitState.OPEN);
            return;
        }
        if (state == CircuitState.CLOSED) {
            int currentFailures = failureCount.incrementAndGet();
            if (currentFailures >= failureThreshold) {
                transitionTo(CircuitState.OPEN);
            }
        }
    }

    /**
     * Returns the current state of this circuit breaker.
     *
     * @return current {@link CircuitState}
     */
    public CircuitState getState() {
        return state;
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private boolean recoveryTimeoutElapsed() {
        return System.currentTimeMillis() - lastFailureTime >= recoveryTimeoutMs;
    }

    private synchronized void transitionTo(CircuitState target) {
        state = target;
    }
}
