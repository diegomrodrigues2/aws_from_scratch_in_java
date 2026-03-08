package com.mycloud.compute.vmm;

import java.util.function.Consumer;
import com.mycloud.vpc.data.VirtualPacket;

/**
 * Stable interface for the virtualization runtime (Abstract Factory product).
 * Implementations: MockVMMProvider (tests/dev), KVMProvider (future).
 *
 * All operations may throw {@link VMMException}; callers should check
 * {@link VMMException#isTransient()} to decide whether to retry.
 */
public interface VMMProvider {

    VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef);

    void startVM(String instanceId);

    void stopVM(String instanceId);

    void rebootVM(String instanceId);

    void terminateVM(String instanceId);

    VMStatus getVMStatus(String instanceId);

    void attachDisk(String instanceId, VirtualDisk disk);

    void detachDisk(String instanceId, String diskId);

    void attachNetworkDevice(String instanceId, VirtualNetworkDevice device);

    void detachNetworkDevice(String instanceId, String deviceId);

    /**
     * Registers an egress interception callback for the given instance.
     * The callback is invoked whenever the VM sends a network packet.
     * If a callback was already registered for this instance, it is replaced.
     *
     * @param instanceId the instance to intercept egress traffic from
     * @param callback   invoked with each outgoing {@link VirtualPacket}
     * @throws VMMException if instanceId does not correspond to a known VM
     */
    void interceptEgress(String instanceId, Consumer<VirtualPacket> callback);

    /**
     * Delivers a packet to the virtual network interface of the destination instance.
     *
     * @param instanceId the destination instance
     * @param packet     the packet to deliver
     * @throws VMMException if instanceId does not correspond to a VM in RUNNING state
     */
    void deliverPacket(String instanceId, VirtualPacket packet);
}
