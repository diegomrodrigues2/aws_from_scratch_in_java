package com.mycloud.compute.vmm;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Mock implementation of VirtualMachine for testing and development.
 */
public class MockVirtualMachine implements VirtualMachine {

    private final String instanceId;
    private final int vCPUs;
    private final long memoryMB;
    private final String imageRef;
    private final AtomicReference<VMStatus> status;

    public MockVirtualMachine(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        this.instanceId = instanceId;
        this.vCPUs = vCPUs;
        this.memoryMB = memoryMB;
        this.imageRef = imageRef;
        this.status = new AtomicReference<>(VMStatus.CREATING);
    }

    @Override public String getInstanceId() { return instanceId; }
    @Override public VMStatus getStatus() { return status.get(); }
    @Override public int getVCPUs() { return vCPUs; }
    @Override public long getMemoryMB() { return memoryMB; }
    @Override public String getImageRef() { return imageRef; }

    /** Package-private: allows MockVMMProvider to update status during lifecycle transitions. */
    void setStatus(VMStatus newStatus) { status.set(newStatus); }
}
