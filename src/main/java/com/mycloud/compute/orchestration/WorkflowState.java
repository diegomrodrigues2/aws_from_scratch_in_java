package com.mycloud.compute.orchestration;

/** Internal workflow states for the RunInstances orchestration pipeline. */
public enum WorkflowState {
    ACCEPTED,
    ADMITTED,
    RESOLVED,
    SCHEDULED,
    ALLOCATED,
    PROVISIONING,
    BOOTING,
    RUNNING,
    ROLLBACK_PENDING,
    FAILED
}
