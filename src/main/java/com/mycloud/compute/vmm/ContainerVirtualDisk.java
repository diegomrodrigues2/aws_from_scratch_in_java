package com.mycloud.compute.vmm;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Concrete VirtualDisk implementation representing a named volume managed by the container CLI.
 * The volume mount path is derived as {@code /mnt/<diskId>}.
 */
public class ContainerVirtualDisk implements VirtualDisk {

    private final String diskId;
    private final long sizeBytes;
    private final AtomicBoolean attached;

    public ContainerVirtualDisk(String diskId, long sizeBytes) {
        this.diskId = diskId;
        this.sizeBytes = sizeBytes;
        this.attached = new AtomicBoolean(false);
    }

    @Override public String getDiskId() { return diskId; }
    @Override public long getSizeBytes() { return sizeBytes; }
    @Override public boolean isAttached() { return attached.get(); }

    /** Returns the volume mount path for this disk inside the container. */
    public String getMountPath() { return "/mnt/" + diskId; }

    /** Package-private: allows the provider to update attached state. */
    void setAttached(boolean value) { attached.set(value); }
}
