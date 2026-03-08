package com.mycloud.compute.repository;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.lifecycle.InstanceState;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Persistence contract for {@link InstanceAggregate} entities.
 * Requirements: 1.4, NF-1.2
 */
public interface InstanceRepository {

    /** Returns the instance with the given ID, or empty if not found. O(1). */
    Optional<InstanceAggregate> findById(InstanceId instanceId);

    /** Returns all instances belonging to the given account. */
    List<InstanceAggregate> findByAccountId(String accountId);

    /** Returns all instances in the given VPC. */
    List<InstanceAggregate> findByVpcId(String vpcId);

    /** Returns all instances matching the given state. */
    List<InstanceAggregate> findByState(InstanceState state);

    /** Returns all instances that contain all of the given tag key-value pairs. */
    List<InstanceAggregate> findByTags(Map<String, String> tags);

    /** Persists or replaces an instance aggregate. */
    void save(InstanceAggregate instance);

    /** Removes the instance with the given ID. */
    void delete(InstanceId instanceId);
}
