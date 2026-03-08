package com.mycloud.observability.repository;

import com.mycloud.observability.GoldenSignals;

import java.util.Optional;
import java.util.Set;

/**
 * Repository contract for persisting and retrieving GoldenSignals by service name.
 */
public interface MetricsRepository {

    /** Returns the GoldenSignals for the given service, or empty if not yet registered. */
    Optional<GoldenSignals> findByService(String serviceName);

    /** Persists (or replaces) the GoldenSignals for the given service. */
    void save(String serviceName, GoldenSignals signals);

    /** Returns all registered service names. */
    Set<String> findAllServiceNames();
}
