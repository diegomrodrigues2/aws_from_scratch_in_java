package com.mycloud.compute.vmm;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Mock implementation of VirtualNetworkDevice for testing and development.
 */
public class MockVirtualNetworkDevice implements VirtualNetworkDevice {

    private final String deviceId;
    private final String macAddress;
    private final AtomicBoolean attached;

    public MockVirtualNetworkDevice(String deviceId, String macAddress) {
        this.deviceId = deviceId;
        this.macAddress = macAddress;
        this.attached = new AtomicBoolean(false);
    }

    @Override public String getDeviceId() { return deviceId; }
    @Override public String getMacAddress() { return macAddress; }
    @Override public boolean isAttached() { return attached.get(); }

    void setAttached(boolean value) { attached.set(value); }
}
