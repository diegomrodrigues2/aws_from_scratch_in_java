package com.mycloud.compute.vmm;

/**
 * Abstract Factory (GoF) for creating families of virtualization runtime objects.
 * Allows swapping the hypervisor (Mock, KVM, Firecracker) without changing orchestration code.
 */
public interface VMMProviderFactory {

    /** Creates the VMMProvider for this factory family. */
    VMMProvider createProvider();

    /** Creates a virtual disk with the given ID and size. */
    VirtualDisk createDisk(String diskId, long sizeBytes);

    /** Creates a virtual network device with the given ID and MAC address. */
    VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress);
}
