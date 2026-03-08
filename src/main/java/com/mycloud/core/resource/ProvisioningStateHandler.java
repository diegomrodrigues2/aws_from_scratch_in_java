package com.mycloud.core.resource;

import java.util.Set;

/**
 * State Pattern: handler for the {@link ResourceState#PROVISIONING} state.
 * Allows transitions to ACTIVE (success) or FAILED (error).
 */
public class ProvisioningStateHandler implements ResourceStateHandler {

    @Override
    public Set<ResourceState> allowedTransitions() {
        return Set.of(ResourceState.ACTIVE, ResourceState.FAILED);
    }

    @Override
    public void onEnter(CloudResource resource) {
        // No-op: provisioning begins when the resource is created
    }

    @Override
    public void onExit(CloudResource resource) {
        // No-op: clean-up handled by the target state
    }
}
