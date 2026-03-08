package com.mycloud.compute.repository;

import com.mycloud.compute.instance.InstanceType;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for {@link InstanceType} definitions.
 * Requirements: 1.10
 */
public interface InstanceTypeRepository {

    /** Returns the instance type with the given ID, or empty if not found. O(1). */
    Optional<InstanceType> findById(String typeId);

    /** Returns all available instance types. */
    List<InstanceType> findAll();

    /** Persists or replaces an instance type definition. */
    void save(InstanceType instanceType);

    /** Removes the instance type with the given ID. */
    void delete(String typeId);
}
