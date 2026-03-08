package com.mycloud.compute.vmm;

/**
 * Product interface representing a virtual machine managed by a VMMProvider.
 * Implementations are created by VMMProviderFactory and managed via VMMProvider operations.
 */
public interface VirtualMachine {
    String getInstanceId();
    VMStatus getStatus();
    int getVCPUs();
    long getMemoryMB();
    String getImageRef();
}
