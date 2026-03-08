package com.mycloud.compute.repository;

import com.mycloud.compute.storage.Volume;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for {@link Volume} entities.
 * Requirements: 6.2
 */
public interface VolumeRepository {

    /** Returns the volume with the given ID, or empty if not found. O(1). */
    Optional<Volume> findById(String volumeId);

    /** Returns all volumes belonging to the given account. */
    List<Volume> findByAccountId(String accountId);

    /** Returns all volumes currently attached to the given instance. */
    List<Volume> findByInstanceId(String instanceId);

    /** Returns all volumes in the given availability zone. */
    List<Volume> findByAvailabilityZone(String availabilityZone);

    /** Persists or replaces a volume. */
    void save(Volume volume);

    /** Removes the volume with the given ID. */
    void delete(String volumeId);
}
