package com.mycloud.discovery.repository;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;

import java.util.Collection;
import java.util.Optional;

/**
 * Repository abstraction for storing and querying {@link ServiceInstance} objects.
 *
 * <p>Requirements: 5.5, 5.6, 5.7, 5.8
 */
public interface ServiceInstanceRepository {

    /**
     * Persists or replaces a service instance.
     *
     * @param instance the instance to save
     */
    void save(ServiceInstance instance);

    /**
     * Removes a service instance by its composite key.
     *
     * @param serviceId  the service identifier
     * @param instanceId the instance identifier
     */
    void delete(String serviceId, String instanceId);

    /**
     * Finds a specific instance by its composite key.
     *
     * @param serviceId  the service identifier
     * @param instanceId the instance identifier
     * @return an {@link Optional} containing the instance, or empty if not found
     */
    Optional<ServiceInstance> findByServiceAndInstanceId(String serviceId, String instanceId);

    /**
     * Returns all instances registered under the given service name.
     *
     * @param serviceId the service identifier
     * @return all instances for the service (may be empty)
     */
    Collection<ServiceInstance> findByServiceId(String serviceId);

    /**
     * Returns all instances across all services.
     *
     * @return all registered instances
     */
    Collection<ServiceInstance> findAll();

    /**
     * Returns all instances for a service that match the given health status.
     *
     * @param serviceId the service identifier
     * @param status    the desired health status
     * @return matching instances
     */
    Collection<ServiceInstance> findByServiceIdAndStatus(String serviceId, HealthStatus status);

    /**
     * Returns all instances that contain all of the given metadata key-value pairs (tag query).
     *
     * @param tags key-value pairs that must all be present in the instance metadata
     * @return instances matching all tags
     */
    Collection<ServiceInstance> findByTags(java.util.Map<String, String> tags);
}
