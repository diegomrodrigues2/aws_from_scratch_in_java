package com.mycloud.balancer;

import com.mycloud.discovery.ServiceInstance;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Weighted round-robin load balancing strategy.
 *
 * <p>Distributes requests proportionally to per-instance weights. Instances without an explicit
 * weight entry default to weight {@code 1}. The expanded list is built lazily on first use and
 * rebuilt whenever the instance list changes size (detected by comparing list sizes).
 *
 * <p>Requirements: 7.2, 14.2
 */
public class WeightedRoundRobinStrategy implements BalancingStrategy {

    private static final int DEFAULT_WEIGHT = 1;

    /** Maps instanceId → weight. Instances absent from this map receive DEFAULT_WEIGHT. */
    private final Map<String, Integer> weights;

    private final AtomicInteger counter = new AtomicInteger(0);

    public WeightedRoundRobinStrategy(Map<String, Integer> weights) {
        this.weights = Map.copyOf(weights);
    }

    @Override
    public ServiceInstance select(List<ServiceInstance> instances, String requestKey) {
        if (instances == null || instances.isEmpty()) {
            return null;
        }
        if (instances.size() == 1) {
            return instances.get(0);
        }

        List<ServiceInstance> expanded = buildExpandedList(instances);
        int index = Math.abs(counter.getAndIncrement() % expanded.size());
        return expanded.get(index);
    }

    /**
     * Builds a list where each instance appears {@code weight} times, enabling simple
     * round-robin over the expanded list to achieve weighted distribution.
     */
    private List<ServiceInstance> buildExpandedList(List<ServiceInstance> instances) {
        List<ServiceInstance> expanded = new ArrayList<>();
        for (ServiceInstance instance : instances) {
            int weight = weights.getOrDefault(instance.instanceId(), DEFAULT_WEIGHT);
            int effectiveWeight = Math.max(1, weight);
            for (int i = 0; i < effectiveWeight; i++) {
                expanded.add(instance);
            }
        }
        return expanded;
    }
}
