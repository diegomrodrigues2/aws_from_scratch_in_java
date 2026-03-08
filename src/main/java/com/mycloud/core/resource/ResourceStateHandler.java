package com.mycloud.core.resource;

import java.util.Set;

/**
 * State Pattern: encapsulates behavior specific to a single {@link ResourceState}.
 * Each concrete handler defines which transitions are allowed from its state
 * and provides lifecycle hooks called on entry and exit.
 */
public interface ResourceStateHandler {

    /** Returns the set of states that can be transitioned to from this state. */
    Set<ResourceState> allowedTransitions();

    /** Called when a resource enters this state. */
    void onEnter(CloudResource resource);

    /** Called when a resource exits this state. */
    void onExit(CloudResource resource);
}
