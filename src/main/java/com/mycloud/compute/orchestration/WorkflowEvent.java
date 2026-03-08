package com.mycloud.compute.orchestration;

/**
 * Immutable audit record of a workflow state transition in the RunInstances pipeline.
 */
public record WorkflowEvent(
        String eventId,
        String instanceId,
        WorkflowState previousState,
        WorkflowState newState,
        long timestamp,
        String reason
) {}
