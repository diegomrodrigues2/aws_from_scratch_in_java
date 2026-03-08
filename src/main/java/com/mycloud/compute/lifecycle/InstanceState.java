package com.mycloud.compute.lifecycle;

/** Valid states in the instance lifecycle. */
public enum InstanceState {
    PENDING,
    RUNNING,
    STOPPING,
    STOPPED,
    SHUTTING_DOWN,
    TERMINATED
}
