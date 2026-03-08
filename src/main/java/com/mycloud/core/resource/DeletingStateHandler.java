package com.mycloud.core.resource;

import java.util.Set;

/**
 * State Pattern: handler for the {@link ResourceState#DELETING} state.
 * Only allows transition to FAILED if deletion encounters an error.
 */
public class DeletingStateHandler implements ResourceStateHandler {

    @Override
    public Set<ResourceState> allowedTransitions() {
        return Set.of(ResourceState.FAILED);
    }

    @Override
    public void onEnter(CloudResource resource) {
        // No-op: deletion process is initiated externally
    }

    @Override
    public void onExit(CloudResource resource) {
        // No-op
    }
}
