package com.mycloud.balancer;

import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Routes requests to healthy service instances using a pluggable {@link BalancingStrategy}
 * and per-instance {@link CircuitBreaker}s (State Pattern).
 *
 * <h3>Routing algorithm</h3>
 * <ol>
 *   <li>Query {@link ServiceRegistry} for HEALTHY instances of the target service.</li>
 *   <li>Filter out instances whose {@link CircuitBreaker} is OPEN (not allowing requests).</li>
 *   <li>Delegate selection to the configured {@link BalancingStrategy}.</li>
 *   <li>Throw {@link ServiceUnavailableException} (HTTP 503) when no instance passes the filter.</li>
 * </ol>
 *
 * <p>Circuit breakers are keyed by {@code instanceId} and created lazily on first access.
 * Callers must invoke {@link #recordSuccess(ServiceInstance)} or
 * {@link #recordFailure(ServiceInstance)} after each routed request so the circuit breakers
 * can track instance health over time.
 *
 * <p>Requirements: 7.5, 7.6, 7.7, 7.8, 7.9, 7.10, 7.11, 14.2
 */
public class LoadBalancer {

    private static final int DEFAULT_FAILURE_THRESHOLD = 5;
    private static final long DEFAULT_RECOVERY_TIMEOUT_MS = 30_000L;

    private final ServiceRegistry serviceRegistry;
    private final BalancingStrategy strategy;
    private final ConcurrentHashMap<String, CircuitBreaker> circuitBreakers;
    private final int failureThreshold;
    private final long recoveryTimeoutMs;

    /**
     * Creates a {@code LoadBalancer} with custom circuit-breaker settings.
     *
     * @param serviceRegistry    registry to query for healthy instances
     * @param strategy           algorithm used to select among available instances
     * @param failureThreshold   consecutive failures before a circuit opens
     * @param recoveryTimeoutMs  milliseconds in OPEN state before probing (HALF_OPEN)
     */
    public LoadBalancer(ServiceRegistry serviceRegistry,
                        BalancingStrategy strategy,
                        int failureThreshold,
                        long recoveryTimeoutMs) {
        this.serviceRegistry = Objects.requireNonNull(serviceRegistry, "serviceRegistry must not be null");
        this.strategy = Objects.requireNonNull(strategy, "strategy must not be null");
        if (failureThreshold <= 0) {
            throw new IllegalArgumentException("failureThreshold must be positive");
        }
        if (recoveryTimeoutMs < 0) {
            throw new IllegalArgumentException("recoveryTimeoutMs must be non-negative");
        }
        this.failureThreshold = failureThreshold;
        this.recoveryTimeoutMs = recoveryTimeoutMs;
        this.circuitBreakers = new ConcurrentHashMap<>();
    }

    /**
     * Creates a {@code LoadBalancer} with default circuit-breaker settings
     * (5 failures, 30 s recovery timeout).
     *
     * @param serviceRegistry registry to query for healthy instances
     * @param strategy        algorithm used to select among available instances
     */
    public LoadBalancer(ServiceRegistry serviceRegistry, BalancingStrategy strategy) {
        this(serviceRegistry, strategy, DEFAULT_FAILURE_THRESHOLD, DEFAULT_RECOVERY_TIMEOUT_MS);
    }

    // ── Routing ───────────────────────────────────────────────────────────────

    /**
     * Routes a request to a healthy instance of the given service.
     *
     * @param serviceName the logical service name to route to
     * @param requestKey  opaque key forwarded to the strategy (e.g. for consistent hashing);
     *                    may be {@code null}
     * @return the selected {@link ServiceInstance}
     * @throws ServiceUnavailableException if no healthy instance with an open circuit is available
     */
    public ServiceInstance route(String serviceName, String requestKey)
            throws ServiceUnavailableException {
        Objects.requireNonNull(serviceName, "serviceName must not be null");

        List<ServiceInstance> healthyInstances = serviceRegistry.getHealthyInstances(serviceName);
        List<ServiceInstance> routableInstances = filterByCircuitBreaker(healthyInstances);

        if (routableInstances.isEmpty()) {
            throw new ServiceUnavailableException(serviceName);
        }

        return strategy.select(routableInstances, requestKey);
    }

    // ── Circuit breaker feedback ───────────────────────────────────────────────

    /**
     * Records a successful response for the given instance.
     * Delegates to the instance's {@link CircuitBreaker#recordSuccess()}.
     *
     * @param instance the instance that handled the request successfully
     */
    public void recordSuccess(ServiceInstance instance) {
        Objects.requireNonNull(instance, "instance must not be null");
        circuitBreakerFor(instance.instanceId()).recordSuccess();
    }

    /**
     * Records a failed response for the given instance.
     * Delegates to the instance's {@link CircuitBreaker#recordFailure()}.
     *
     * @param instance the instance that failed to handle the request
     */
    public void recordFailure(ServiceInstance instance) {
        Objects.requireNonNull(instance, "instance must not be null");
        circuitBreakerFor(instance.instanceId()).recordFailure();
    }

    // ── Inspection ────────────────────────────────────────────────────────────

    /**
     * Returns the {@link CircuitBreaker} for the given instance ID.
     * A new breaker in CLOSED state is created lazily if none exists yet.
     *
     * @param instanceId the instance identifier
     * @return the circuit breaker for that instance
     */
    public CircuitBreaker getCircuitBreaker(String instanceId) {
        Objects.requireNonNull(instanceId, "instanceId must not be null");
        return circuitBreakerFor(instanceId);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private List<ServiceInstance> filterByCircuitBreaker(List<ServiceInstance> instances) {
        return instances.stream()
                .filter(instance -> circuitBreakerFor(instance.instanceId()).allowRequest())
                .collect(Collectors.toList());
    }

    private CircuitBreaker circuitBreakerFor(String instanceId) {
        return circuitBreakers.computeIfAbsent(
                instanceId,
                id -> new CircuitBreaker(failureThreshold, recoveryTimeoutMs));
    }
}
