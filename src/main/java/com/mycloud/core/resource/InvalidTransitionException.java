package com.mycloud.core.resource;

/**
 * Thrown when a state transition that is not allowed by the current
 * {@link ResourceStateHandler} is requested.
 */
public class InvalidTransitionException extends Exception {

    private final ResourceState currentState;
    private final ResourceState attemptedState;

    public InvalidTransitionException(ResourceState currentState, ResourceState attemptedState) {
        super(String.format(
                "Invalid transition: cannot move from %s to %s",
                currentState, attemptedState));
        this.currentState = currentState;
        this.attemptedState = attemptedState;
    }

    public ResourceState getCurrentState() {
        return currentState;
    }

    public ResourceState getAttemptedState() {
        return attemptedState;
    }
}
