package com.mycloud.compute.vmm;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Concrete VirtualNetworkDevice implementation representing a container network attachment.
 */
public class ContainerVirtualNetworkDevice implements VirtualNetworkDevice {

    private final String deviceId;
    private final String macAddress;
    private final AtomicBoolean attached;

    public ContainerVirtualNetworkDevice(String deviceId, String macAddress) {
        this.deviceId = deviceId;
        this.macAddress = macAddress;
        this.attached = new AtomicBoolean(false);
    }

    @Override public String getDeviceId() { return deviceId; }
    @Override public String getMacAddress() { return macAddress; }
    @Override public boolean isAttached() { return attached.get(); }

    /** Package-private: allows the provider to update attached state. */
    void setAttached(boolean value) { attached.set(value); }
}
