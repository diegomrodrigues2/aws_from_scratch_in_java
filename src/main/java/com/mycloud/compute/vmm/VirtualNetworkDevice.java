package com.mycloud.compute.vmm;

/**
 * Product interface representing a virtual network device managed by a VMMProvider.
 */
public interface VirtualNetworkDevice {
    String getDeviceId();
    String getMacAddress();
    boolean isAttached();
}
