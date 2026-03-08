package com.mycloud.compute.lifecycle;

/**
 * Immutable record of a state transition in the instance lifecycle.
 */
public record LifecycleEvent(
        String eventId,
        String instanceId,
        InstanceState previousState,
        InstanceState newState,
        long timestamp,
        String reason
) {}
