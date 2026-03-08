package com.mycloud.core.resource;

/**
 * Valid lifecycle states for a {@link CloudResource}.
 * Transitions are governed by {@link ResourceStateMachine}.
 */
public enum ResourceState {
    PROVISIONING,
    ACTIVE,
    DELETING,
    FAILED
}
