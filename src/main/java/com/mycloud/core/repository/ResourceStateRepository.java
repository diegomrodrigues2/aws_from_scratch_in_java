package com.mycloud.core.repository;

import com.mycloud.core.identity.URN;
import com.mycloud.core.resource.StateTransitionEvent;

import java.util.List;

/**
 * Persistence contract for the ordered history of state transitions
 * recorded by {@link com.mycloud.core.resource.ResourceStateMachine}.
 */
public interface ResourceStateRepository {

    /** Appends a transition event to the ordered history of the given resource. */
    void save(StateTransitionEvent event);

    /**
     * Returns all transition events for the given resource URN in the order
     * they were recorded (oldest first).
     */
    List<StateTransitionEvent> findByUrn(URN resourceUrn);
}
