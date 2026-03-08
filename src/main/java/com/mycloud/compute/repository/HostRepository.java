package com.mycloud.compute.repository;

import com.mycloud.compute.placement.HostCandidate;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for {@link HostCandidate} entities.
 * Requirements: 12.1
 */
public interface HostRepository {

    /** Returns the host with the given ID, or empty if not found. O(1). */
    Optional<HostCandidate> findById(String hostId);

    /** Returns all hosts in the given availability zone. */
    List<HostCandidate> findByAvailabilityZone(String availabilityZone);

    /** Returns all known hosts. */
    List<HostCandidate> findAll();

    /** Persists or replaces a host candidate. */
    void save(HostCandidate host);

    /** Removes the host with the given ID. */
    void delete(String hostId);
}
