package com.mycloud.compute.orchestration;

/**
 * Thrown when the Orchestrator workflow fails at a specific state.
 * Carries the state at which the failure occurred for diagnostics.
 */
public class OrchestratorException extends Exception {

    private final WorkflowState failedAtState;

    public OrchestratorException(String message, WorkflowState failedAtState) {
        super(message);
        this.failedAtState = failedAtState;
    }

    public OrchestratorException(String message, WorkflowState failedAtState, Throwable cause) {
        super(message, cause);
        this.failedAtState = failedAtState;
    }

    public WorkflowState getFailedAtState() {
        return failedAtState;
    }
}
