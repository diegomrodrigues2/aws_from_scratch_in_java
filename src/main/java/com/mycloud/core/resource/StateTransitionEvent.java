package com.mycloud.core.resource;

import com.mycloud.core.identity.URN;

/**
 * Immutable record of a single state transition for a {@link CloudResource}.
 * Emitted by {@link ResourceStateMachine} on every successful transition.
 */
public record StateTransitionEvent(
        URN resourceUrn,
        ResourceState previousState,
        ResourceState newState,
        long timestamp) {
}
