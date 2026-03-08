package com.mycloud.core.resource;

import java.util.Set;

/**
 * State Pattern: handler for the {@link ResourceState#FAILED} state.
 * Terminal state — no further transitions are allowed.
 */
public class FailedStateHandler implements ResourceStateHandler {

    @Override
    public Set<ResourceState> allowedTransitions() {
        return Set.of();
    }

    @Override
    public void onEnter(CloudResource resource) {
        // No-op: failure is recorded by the state machine
    }

    @Override
    public void onExit(CloudResource resource) {
        // No-op: terminal state, never exits
    }
}
