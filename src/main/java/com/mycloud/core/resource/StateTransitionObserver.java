package com.mycloud.core.resource;

/**
 * Observer Pattern: receives notifications on every successful state transition
 * performed by {@link ResourceStateMachine}.
 */
public interface StateTransitionObserver {

    void onTransition(StateTransitionEvent event);
}
