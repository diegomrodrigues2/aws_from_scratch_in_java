package com.mycloud.balancer;

import com.mycloud.discovery.ServiceInstance;

import java.util.List;

/**
 * Strategy interface for load balancing algorithms.
 *
 * <p>Implementations select a target {@link ServiceInstance} from a list of healthy candidates
 * given an optional request key (used for affinity-based strategies like Consistent Hashing).
 *
 * <p>Requirements: 7.1, 7.2, 7.3, 7.4, 14.2
 */
public interface BalancingStrategy {

    /**
     * Selects a {@link ServiceInstance} from the provided list.
     *
     * @param instances  non-null list of candidate instances (may be empty)
     * @param requestKey opaque key used by affinity-based strategies; may be {@code null}
     * @return the selected instance, or {@code null} if {@code instances} is empty
     */
    ServiceInstance select(List<ServiceInstance> instances, String requestKey);
}
