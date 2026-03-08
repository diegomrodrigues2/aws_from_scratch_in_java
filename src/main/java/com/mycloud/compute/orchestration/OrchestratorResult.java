package com.mycloud.compute.orchestration;

import java.util.List;
import java.util.Objects;

/**
 * Result returned by {@link Orchestrator#orchestrate} on completion.
 * Contains the provisioned instance IDs and the final workflow state.
 */
public record OrchestratorResult(
        List<String> instanceIds,
        WorkflowState finalState
) {
    public OrchestratorResult {
        Objects.requireNonNull(instanceIds, "instanceIds must not be null");
        Objects.requireNonNull(finalState, "finalState must not be null");
        instanceIds = List.copyOf(instanceIds);
    }
}
