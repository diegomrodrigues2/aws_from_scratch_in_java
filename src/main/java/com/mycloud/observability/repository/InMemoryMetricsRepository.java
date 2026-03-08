package com.mycloud.observability.repository;

import com.mycloud.observability.GoldenSignals;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of MetricsRepository backed by a ConcurrentHashMap.
 */
public class InMemoryMetricsRepository implements MetricsRepository {

    private final ConcurrentHashMap<String, GoldenSignals> store = new ConcurrentHashMap<>();

    @Override
    public Optional<GoldenSignals> findByService(String serviceName) {
        return Optional.ofNullable(store.get(serviceName));
    }

    @Override
    public void save(String serviceName, GoldenSignals signals) {
        store.put(serviceName, signals);
    }

    @Override
    public Set<String> findAllServiceNames() {
        return store.keySet();
    }
}
