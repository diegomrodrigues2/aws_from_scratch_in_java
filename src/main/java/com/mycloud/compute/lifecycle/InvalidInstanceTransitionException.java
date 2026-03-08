package com.mycloud.compute.lifecycle;

/**
 * Thrown when an invalid state transition is attempted on an instance.
 * Requirements: 2.5
 */
public class InvalidInstanceTransitionException extends RuntimeException {

    private final InstanceState currentState;
    private final InstanceState targetState;

    public InvalidInstanceTransitionException(String instanceId,
                                              InstanceState currentState,
                                              InstanceState targetState) {
        super(String.format(
                "Invalid transition for instance '%s': %s → %s is not allowed",
                instanceId, currentState, targetState));
        this.currentState = currentState;
        this.targetState = targetState;
    }

    public InstanceState getCurrentState() { return currentState; }

    public InstanceState getTargetState() { return targetState; }
}
