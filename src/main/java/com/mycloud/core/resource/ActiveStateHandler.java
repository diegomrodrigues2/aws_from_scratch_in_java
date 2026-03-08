package com.mycloud.core.resource;

import java.util.Set;

/**
 * State Pattern: handler for the {@link ResourceState#ACTIVE} state.
 * Allows transitions to DELETING (graceful removal) or FAILED (error).
 */
public class ActiveStateHandler implements ResourceStateHandler {

    @Override
    public Set<ResourceState> allowedTransitions() {
        return Set.of(ResourceState.DELETING, ResourceState.FAILED);
    }

    @Override
    public void onEnter(CloudResource resource) {
        // No-op: resource is now fully operational
    }

    @Override
    public void onExit(CloudResource resource) {
        // No-op: clean-up handled by the target state
    }
}
