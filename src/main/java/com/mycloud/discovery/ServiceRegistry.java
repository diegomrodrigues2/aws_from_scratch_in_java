package com.mycloud.discovery;

import com.mycloud.discovery.repository.ServiceInstanceRepository;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Central registry of active service instances (Singleton, Observer Pattern).
 *
 * <p>Instances are stored via a {@link ServiceInstanceRepository} abstraction.
 * Observers are notified on every topology change (REGISTERED, DEREGISTERED, HEALTH_CHANGED).
 *
 * <p>Supports both client-side discovery (callers receive the full instance list) and
 * server-side discovery (LoadBalancer queries this registry directly).
 *
 * <p>Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7, 5.8, 5.11, 14.5
 */
public final class ServiceRegistry {

    // ── Singleton ────────────────────────────────────────────────────────────

    private static volatile ServiceRegistry instance;

    /**
     * Returns the singleton instance, creating it with an
     * {@link com.mycloud.discovery.repository.InMemoryServiceInstanceRepository} on first call.
     */
    public static ServiceRegistry getInstance() {
        if (instance == null) {
            synchronized (ServiceRegistry.class) {
                if (instance == null) {
                    instance = new ServiceRegistry(
                            new com.mycloud.discovery.repository.InMemoryServiceInstanceRepository(),
                            DEFAULT_HEARTBEAT_TIMEOUT_MS);
                }
            }
        }
        return instance;
    }

    /**
     * Resets the singleton — intended for testing only.
     * Not part of the public API.
     */
    static void resetInstance() {
        synchronized (ServiceRegistry.class) {
            instance = null;
        }
    }

    // ── Constants ─────────────────────────────────────────────────────────────

    private static final long DEFAULT_HEARTBEAT_TIMEOUT_MS = 30_000L;

    // ── State ─────────────────────────────────────────────────────────────────

    private final ServiceInstanceRepository repository;
    private final long heartbeatTimeoutMs;

    /** instanceId → last heartbeat timestamp (epoch millis) */
    private final ConcurrentHashMap<String, Long> lastHeartbeats = new ConcurrentHashMap<>();

    private final CopyOnWriteArrayList<TopologyObserver> observers = new CopyOnWriteArrayList<>();

    // ── Constructor ───────────────────────────────────────────────────────────

    /**
     * Creates a registry backed by the given repository and heartbeat timeout.
     *
     * @param repository         storage for service instances
     * @param heartbeatTimeoutMs milliseconds without a heartbeat before an instance is considered stale
     */
    public ServiceRegistry(ServiceInstanceRepository repository, long heartbeatTimeoutMs) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        if (heartbeatTimeoutMs <= 0) {
            throw new IllegalArgumentException("heartbeatTimeoutMs must be positive");
        }
        this.heartbeatTimeoutMs = heartbeatTimeoutMs;
    }

    // ── Registration ──────────────────────────────────────────────────────────

    /**
     * Registers a new service instance.
     * Emits a {@link TopologyEvent.EventType#REGISTERED} event.
     *
     * @param instance the instance to register
     * @throws IllegalArgumentException if instance is null
     */
    public void register(ServiceInstance instance) {
        Objects.requireNonNull(instance, "instance must not be null");
        repository.save(instance);
        lastHeartbeats.put(instance.instanceId(), System.currentTimeMillis());
        notifyObservers(new TopologyEvent(TopologyEvent.EventType.REGISTERED, instance, System.currentTimeMillis()));
    }

    /**
     * Deregisters a service instance.
     * Emits a {@link TopologyEvent.EventType#DEREGISTERED} event if the instance existed.
     *
     * @param serviceId  the service identifier
     * @param instanceId the instance identifier
     */
    public void deregister(String serviceId, String instanceId) {
        Objects.requireNonNull(serviceId, "serviceId must not be null");
        Objects.requireNonNull(instanceId, "instanceId must not be null");

        repository.findByServiceAndInstanceId(serviceId, instanceId).ifPresent(existing -> {
            repository.delete(serviceId, instanceId);
            lastHeartbeats.remove(instanceId);
            notifyObservers(new TopologyEvent(TopologyEvent.EventType.DEREGISTERED, existing, System.currentTimeMillis()));
        });
    }

    // ── Heartbeat ─────────────────────────────────────────────────────────────

    /**
     * Records a heartbeat for the given instance, keeping it alive.
     * If the instance has become stale (no heartbeat within timeout), it is re-marked HEALTHY.
     *
     * @param serviceId  the service identifier
     * @param instanceId the instance identifier
     * @throws IllegalArgumentException if the instance is not registered
     */
    public void heartbeat(String serviceId, String instanceId) {
        Objects.requireNonNull(serviceId, "serviceId must not be null");
        Objects.requireNonNull(instanceId, "instanceId must not be null");

        ServiceInstance existing = repository.findByServiceAndInstanceId(serviceId, instanceId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Instance not found: serviceId=" + serviceId + ", instanceId=" + instanceId));

        lastHeartbeats.put(instanceId, System.currentTimeMillis());

        if (existing.status() != HealthStatus.HEALTHY) {
            ServiceInstance updated = existing.withStatus(HealthStatus.HEALTHY);
            repository.save(updated);
            notifyObservers(new TopologyEvent(TopologyEvent.EventType.HEALTH_CHANGED, updated, System.currentTimeMillis()));
        }
    }

    /**
     * Marks instances that have not sent a heartbeat within the configured timeout as UNHEALTHY.
     * Emits {@link TopologyEvent.EventType#HEALTH_CHANGED} for each affected instance.
     *
     * <p>This method should be called periodically by a scheduler (e.g., from {@code HealthChecker}).
     */
    public void evictStaleInstances() {
        long now = System.currentTimeMillis();
        for (ServiceInstance instance : repository.findAll()) {
            Long lastBeat = lastHeartbeats.get(instance.instanceId());
            boolean stale = lastBeat == null || (now - lastBeat) > heartbeatTimeoutMs;
            if (stale && instance.status() == HealthStatus.HEALTHY) {
                ServiceInstance unhealthy = instance.withStatus(HealthStatus.UNHEALTHY);
                repository.save(unhealthy);
                notifyObservers(new TopologyEvent(TopologyEvent.EventType.HEALTH_CHANGED, unhealthy, now));
            }
        }
    }

    // ── Queries ───────────────────────────────────────────────────────────────

    /**
     * Returns all HEALTHY instances for the given service (server-side discovery).
     *
     * @param serviceId the service identifier
     * @return unmodifiable list of healthy instances
     */
    public List<ServiceInstance> getHealthyInstances(String serviceId) {
        Objects.requireNonNull(serviceId, "serviceId must not be null");
        return List.copyOf(repository.findByServiceIdAndStatus(serviceId, HealthStatus.HEALTHY));
    }

    /**
     * Returns all instances for the given service regardless of health status (client-side discovery).
     *
     * @param serviceId the service identifier
     * @return unmodifiable list of all instances
     */
    public List<ServiceInstance> getAllInstances(String serviceId) {
        Objects.requireNonNull(serviceId, "serviceId must not be null");
        return List.copyOf(repository.findByServiceId(serviceId));
    }

    /**
     * Returns all registered instances across all services.
     * Primarily used by {@link HealthChecker} to probe every known instance.
     *
     * @return unmodifiable list of all instances
     */
    public List<ServiceInstance> findAll() {
        return List.copyOf(repository.findAll());
    }

    /**
     * Returns all instances that match all of the given metadata tags.
     *
     * @param tags key-value pairs that must all be present in the instance metadata
     * @return unmodifiable list of matching instances
     */
    public List<ServiceInstance> findByTags(Map<String, String> tags) {
        Objects.requireNonNull(tags, "tags must not be null");
        return List.copyOf(repository.findByTags(tags));
    }

    /**
     * Returns all instances with the given health status across all services.
     *
     * @param serviceId the service identifier
     * @param status    the desired health status
     * @return unmodifiable list of matching instances
     */
    public List<ServiceInstance> findByStatus(String serviceId, HealthStatus status) {
        Objects.requireNonNull(serviceId, "serviceId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        return List.copyOf(repository.findByServiceIdAndStatus(serviceId, status));
    }

    // ── Observer management ───────────────────────────────────────────────────

    /**
     * Registers a topology observer to be notified on every topology change.
     *
     * @param observer the observer to add
     */
    public void addObserver(TopologyObserver observer) {
        Objects.requireNonNull(observer, "observer must not be null");
        observers.add(observer);
    }

    /**
     * Removes a previously registered topology observer.
     *
     * @param observer the observer to remove
     */
    public void removeObserver(TopologyObserver observer) {
        observers.remove(observer);
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private void notifyObservers(TopologyEvent event) {
        for (TopologyObserver observer : observers) {
            observer.onTopologyChange(event);
        }
    }
}
