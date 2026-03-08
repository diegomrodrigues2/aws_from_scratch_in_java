package com.mycloud.compute.agent;

import com.mycloud.compute.lifecycle.InstanceState;

import java.util.Map;

/**
 * Real state of an instance as observed and reported by the HostAgent to the ControlPlane.
 * {@code error} is nullable (null when no error is present).
 */
public record ObservedInstanceState(
        String instanceId,
        InstanceState currentPhase,
        String health,
        long appliedVersion,
        Map<String, String> effectiveAllocations,
        String error,
        boolean errorIsTransient,
        long timestamp
) {}
