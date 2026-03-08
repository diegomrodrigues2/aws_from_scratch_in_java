package com.mycloud.discovery;

import java.util.Objects;

/**
 * Event emitted by {@link ServiceRegistry} when the service topology changes.
 *
 * <p>Requirements: 5.11, 14.5
 */
public record TopologyEvent(EventType type, ServiceInstance instance, long timestamp) {

    public enum EventType {
        REGISTERED,
        DEREGISTERED,
        HEALTH_CHANGED
    }

    public TopologyEvent {
        Objects.requireNonNull(type, "type must not be null");
        Objects.requireNonNull(instance, "instance must not be null");
    }
}
