package com.mycloud.discovery.repository;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-memory, thread-safe implementation of {@link ServiceInstanceRepository}.
 *
 * <p>Uses a two-level {@link ConcurrentHashMap}: serviceId → instanceId → instance.
 * Suitable for single-node deployments and testing.
 *
 * <p>Requirements: 5.5, 5.6, 5.7, 5.8
 */
public final class InMemoryServiceInstanceRepository implements ServiceInstanceRepository {

    /** serviceId → (instanceId → ServiceInstance) */
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ServiceInstance>> store =
            new ConcurrentHashMap<>();

    @Override
    public void save(ServiceInstance instance) {
        store.computeIfAbsent(instance.serviceId(), k -> new ConcurrentHashMap<>())
             .put(instance.instanceId(), instance);
    }

    @Override
    public void delete(String serviceId, String instanceId) {
        ConcurrentHashMap<String, ServiceInstance> instances = store.get(serviceId);
        if (instances != null) {
            instances.remove(instanceId);
            if (instances.isEmpty()) {
                store.remove(serviceId, instances);
            }
        }
    }

    @Override
    public Optional<ServiceInstance> findByServiceAndInstanceId(String serviceId, String instanceId) {
        ConcurrentHashMap<String, ServiceInstance> instances = store.get(serviceId);
        if (instances == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(instances.get(instanceId));
    }

    @Override
    public Collection<ServiceInstance> findByServiceId(String serviceId) {
        ConcurrentHashMap<String, ServiceInstance> instances = store.get(serviceId);
        if (instances == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableCollection(instances.values());
    }

    @Override
    public Collection<ServiceInstance> findAll() {
        return store.values().stream()
                .flatMap(m -> m.values().stream())
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public Collection<ServiceInstance> findByServiceIdAndStatus(String serviceId, HealthStatus status) {
        return findByServiceId(serviceId).stream()
                .filter(i -> i.status() == status)
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public Collection<ServiceInstance> findByTags(Map<String, String> tags) {
        if (tags == null || tags.isEmpty()) {
            return findAll();
        }
        return findAll().stream()
                .filter(i -> i.metadata().entrySet().containsAll(tags.entrySet()))
                .collect(Collectors.toUnmodifiableList());
    }
}
