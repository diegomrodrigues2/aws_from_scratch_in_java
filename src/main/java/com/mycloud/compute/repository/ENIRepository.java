package com.mycloud.compute.repository;

import com.mycloud.compute.network.ENI;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for {@link ENI} entities.
 * Requirements: 5.2
 */
public interface ENIRepository {

    /** Returns the ENI with the given ID, or empty if not found. O(1). */
    Optional<ENI> findById(String eniId);

    /** Returns all ENIs in the given subnet (used for IP uniqueness checks). */
    List<ENI> findBySubnetId(String subnetId);

    /** Returns all ENIs attached to the given instance. */
    List<ENI> findByInstanceId(String instanceId);

    /** Returns all ENIs within the given VPC. */
    List<ENI> findByVpcId(String vpcId);

    /** Persists or replaces an ENI. */
    void save(ENI eni);

    /** Removes the ENI with the given ID. */
    void delete(String eniId);
}
