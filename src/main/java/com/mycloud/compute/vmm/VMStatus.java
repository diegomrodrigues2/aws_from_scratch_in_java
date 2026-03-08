package com.mycloud.compute.vmm;

/**
 * Status of a virtual machine as reported by the VMMProvider.
 */
public enum VMStatus {
    CREATING,
    RUNNING,
    STOPPING,
    STOPPED,
    REBOOTING,
    TERMINATING,
    TERMINATED,
    ERROR
}
