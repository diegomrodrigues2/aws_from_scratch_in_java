package com.mycloud.compute.repository;

import com.mycloud.compute.admission.LaunchRequest;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for {@link LaunchRequest} entities.
 * Requirements: 1.4
 */
public interface LaunchRequestRepository {

    /** Returns the launch request with the given ID, or empty if not found. O(1). */
    Optional<LaunchRequest> findById(String requestId);

    /** Returns all launch requests for the given account and region. */
    List<LaunchRequest> findByAccountAndRegion(String accountId, String region);

    /** Persists a launch request. */
    void save(LaunchRequest request);

    /** Removes the launch request with the given ID. */
    void delete(String requestId);
}
