package com.mycloud.balancer;

import com.mycloud.discovery.ServiceInstance;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Least-connections load balancing strategy.
 *
 * <p>Routes each request to the instance with the fewest active connections. Connection counts
 * are tracked per {@code instanceId} using atomic counters in a {@link ConcurrentHashMap}.
 * Callers are responsible for calling {@link #incrementConnections(String)} before sending a
 * request and {@link #decrementConnections(String)} when the request completes.
 *
 * <p>Requirements: 7.3, 14.2
 */
public class LeastConnectionsStrategy implements BalancingStrategy {

    private final ConcurrentHashMap<String, AtomicInteger> connectionCounts =
            new ConcurrentHashMap<>();

    @Override
    public ServiceInstance select(List<ServiceInstance> instances, String requestKey) {
        if (instances == null || instances.isEmpty()) {
            return null;
        }
        if (instances.size() == 1) {
            return instances.get(0);
        }

        ServiceInstance best = null;
        int lowestCount = Integer.MAX_VALUE;

        for (ServiceInstance instance : instances) {
            int count = connectionCounts
                    .computeIfAbsent(instance.instanceId(), id -> new AtomicInteger(0))
                    .get();
            if (count < lowestCount) {
                lowestCount = count;
                best = instance;
            }
        }
        return best;
    }

    /**
     * Increments the active connection count for the given instance.
     *
     * @param instanceId the target instance identifier
     */
    public void incrementConnections(String instanceId) {
        connectionCounts.computeIfAbsent(instanceId, id -> new AtomicInteger(0))
                .incrementAndGet();
    }

    /**
     * Decrements the active connection count for the given instance.
     * The count will not go below zero.
     *
     * @param instanceId the target instance identifier
     */
    public void decrementConnections(String instanceId) {
        connectionCounts.computeIfAbsent(instanceId, id -> new AtomicInteger(0))
                .updateAndGet(current -> Math.max(0, current - 1));
    }

    /** Returns the current connection count for the given instance (0 if unknown). */
    public int getConnectionCount(String instanceId) {
        AtomicInteger counter = connectionCounts.get(instanceId);
        return counter == null ? 0 : counter.get();
    }
}
