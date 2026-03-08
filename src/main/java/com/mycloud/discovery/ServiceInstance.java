package com.mycloud.discovery;

import java.util.Map;
import java.util.Objects;

/**
 * Immutable snapshot of a registered service instance.
 *
 * <p>Requirements: 5.1, 5.5
 */
public record ServiceInstance(
        String serviceId,
        String instanceId,
        String host,
        int port,
        String version,
        String healthEndpoint,
        Map<String, String> metadata,
        HealthStatus status) {

    public ServiceInstance {
        Objects.requireNonNull(serviceId, "serviceId must not be null");
        Objects.requireNonNull(instanceId, "instanceId must not be null");
        Objects.requireNonNull(host, "host must not be null");
        Objects.requireNonNull(version, "version must not be null");
        Objects.requireNonNull(healthEndpoint, "healthEndpoint must not be null");
        Objects.requireNonNull(metadata, "metadata must not be null");
        Objects.requireNonNull(status, "status must not be null");
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("port must be between 1 and 65535, got: " + port);
        }
        metadata = Map.copyOf(metadata);
    }

    /** Returns a copy of this instance with the given health status. */
    public ServiceInstance withStatus(HealthStatus newStatus) {
        return new ServiceInstance(serviceId, instanceId, host, port, version, healthEndpoint, metadata, newStatus);
    }
}
