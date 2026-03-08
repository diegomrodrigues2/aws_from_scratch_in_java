package com.mycloud.balancer;

import com.mycloud.discovery.ServiceInstance;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Round-robin load balancing strategy.
 *
 * <p>Distributes requests sequentially across all available instances using a monotonically
 * incrementing {@link AtomicInteger} counter with modulo arithmetic. Thread-safe.
 *
 * <p>Requirements: 7.1, 14.2
 */
public class RoundRobinStrategy implements BalancingStrategy {

    private final AtomicInteger counter = new AtomicInteger(0);

    @Override
    public ServiceInstance select(List<ServiceInstance> instances, String requestKey) {
        if (instances == null || instances.isEmpty()) {
            return null;
        }
        if (instances.size() == 1) {
            return instances.get(0);
        }
        int index = Math.abs(counter.getAndIncrement() % instances.size());
        return instances.get(index);
    }
}
