package com.mycloud.compute.vmm;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Mock implementation of VirtualDisk for testing and development.
 */
public class MockVirtualDisk implements VirtualDisk {

    private final String diskId;
    private final long sizeBytes;
    private final AtomicBoolean attached;

    public MockVirtualDisk(String diskId, long sizeBytes) {
        this.diskId = diskId;
        this.sizeBytes = sizeBytes;
        this.attached = new AtomicBoolean(false);
    }

    @Override public String getDiskId() { return diskId; }
    @Override public long getSizeBytes() { return sizeBytes; }
    @Override public boolean isAttached() { return attached.get(); }

    void setAttached(boolean value) { attached.set(value); }
}
