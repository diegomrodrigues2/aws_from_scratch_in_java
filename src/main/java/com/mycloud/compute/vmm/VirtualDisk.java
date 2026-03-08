package com.mycloud.compute.vmm;

/**
 * Product interface representing a virtual disk managed by a VMMProvider.
 */
public interface VirtualDisk {
    String getDiskId();
    long getSizeBytes();
    boolean isAttached();
}
