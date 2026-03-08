package com.mycloud.compute.vmm;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Container-based implementation of VirtualMachine.
 * Tracks container state with thread-safe status updates via AtomicReference.
 */
public class ContainerVirtualMachine implements VirtualMachine {

    private final String instanceId;
    private final int vCPUs;
    private final long memoryMB;
    private final String imageRef;
    private final AtomicReference<VMStatus> status;

    public ContainerVirtualMachine(String instanceId, int vCPUs, long memoryMB, String imageRef, VMStatus initialStatus) {
        this.instanceId = instanceId;
        this.vCPUs = vCPUs;
        this.memoryMB = memoryMB;
        this.imageRef = imageRef;
        this.status = new AtomicReference<>(initialStatus);
    }

    @Override public String getInstanceId() { return instanceId; }
    @Override public VMStatus getStatus() { return status.get(); }
    @Override public int getVCPUs() { return vCPUs; }
    @Override public long getMemoryMB() { return memoryMB; }
    @Override public String getImageRef() { return imageRef; }

    /** Package-private: allows ContainerVMMProvider to update status during lifecycle transitions. */
    void setStatus(VMStatus newStatus) { status.set(newStatus); }
}
