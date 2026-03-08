package com.mycloud.compute.vmm;

import com.mycloud.vpc.data.VirtualPacket;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Mock VMMProvider for testing and development.
 *
 * Supports configurable failures per operation to simulate transient and terminal errors.
 * Failure configuration is injected via {@link MockVMMConfig}.
 *
 * Thread-safe: uses ConcurrentHashMap for VM and device registries.
 */
public class MockVMMProvider implements VMMProvider {

    private final MockVMMConfig config;
    private final Map<String, MockVirtualMachine> vms = new ConcurrentHashMap<>();
    private final Map<String, Map<String, MockVirtualDisk>> attachedDisks = new ConcurrentHashMap<>();
    private final Map<String, Map<String, MockVirtualNetworkDevice>> attachedNetDevices = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Consumer<VirtualPacket>> egressCallbacks = new ConcurrentHashMap<>();

    public MockVMMProvider(MockVMMConfig config) {
        this.config = config;
    }

    @Override
    public VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        config.checkFailure("createVM");
        MockVirtualMachine vm = new MockVirtualMachine(instanceId, vCPUs, memoryMB, imageRef);
        vm.setStatus(VMStatus.STOPPED); // created but not yet started
        vms.put(instanceId, vm);
        attachedDisks.put(instanceId, new ConcurrentHashMap<>());
        attachedNetDevices.put(instanceId, new ConcurrentHashMap<>());
        return vm;
    }

    @Override
    public void startVM(String instanceId) {
        config.checkFailure("startVM");
        MockVirtualMachine vm = requireVM(instanceId);
        vm.setStatus(VMStatus.RUNNING);
    }

    @Override
    public void stopVM(String instanceId) {
        config.checkFailure("stopVM");
        MockVirtualMachine vm = requireVM(instanceId);
        vm.setStatus(VMStatus.STOPPED);
    }

    @Override
    public void rebootVM(String instanceId) {
        config.checkFailure("rebootVM");
        MockVirtualMachine vm = requireVM(instanceId);
        vm.setStatus(VMStatus.REBOOTING);
        vm.setStatus(VMStatus.RUNNING);
    }

    @Override
    public void terminateVM(String instanceId) {
        config.checkFailure("terminateVM");
        MockVirtualMachine vm = requireVM(instanceId);
        vm.setStatus(VMStatus.TERMINATED);
        vms.remove(instanceId);
        attachedDisks.remove(instanceId);
        attachedNetDevices.remove(instanceId);
    }

    @Override
    public VMStatus getVMStatus(String instanceId) {
        config.checkFailure("getVMStatus");
        MockVirtualMachine vm = vms.get(instanceId);
        return vm != null ? vm.getStatus() : VMStatus.TERMINATED;
    }

    @Override
    public void attachDisk(String instanceId, VirtualDisk disk) {
        config.checkFailure("attachDisk");
        requireVM(instanceId);
        if (!(disk instanceof MockVirtualDisk mockDisk)) {
            throw new VMMException("Incompatible disk type for MockVMMProvider", false);
        }
        attachedDisks.get(instanceId).put(disk.getDiskId(), mockDisk);
        mockDisk.setAttached(true);
    }

    @Override
    public void detachDisk(String instanceId, String diskId) {
        config.checkFailure("detachDisk");
        requireVM(instanceId);
        MockVirtualDisk disk = attachedDisks.get(instanceId).remove(diskId);
        if (disk != null) {
            disk.setAttached(false);
        }
    }

    @Override
    public void attachNetworkDevice(String instanceId, VirtualNetworkDevice device) {
        config.checkFailure("attachNetworkDevice");
        requireVM(instanceId);
        if (!(device instanceof MockVirtualNetworkDevice mockDevice)) {
            throw new VMMException("Incompatible network device type for MockVMMProvider", false);
        }
        attachedNetDevices.get(instanceId).put(device.getDeviceId(), mockDevice);
        mockDevice.setAttached(true);
    }

    @Override
    public void detachNetworkDevice(String instanceId, String deviceId) {
        config.checkFailure("detachNetworkDevice");
        requireVM(instanceId);
        MockVirtualNetworkDevice device = attachedNetDevices.get(instanceId).remove(deviceId);
        if (device != null) {
            device.setAttached(false);
        }
    }

    /** Returns all disk IDs currently attached to the given instance. */
    public Set<String> getAttachedDiskIds(String instanceId) {
        Map<String, MockVirtualDisk> disks = attachedDisks.get(instanceId);
        return disks != null ? disks.keySet() : Set.of();
    }

    /** Returns all network device IDs currently attached to the given instance. */
    public Set<String> getAttachedNetworkDeviceIds(String instanceId) {
        Map<String, MockVirtualNetworkDevice> devices = attachedNetDevices.get(instanceId);
        return devices != null ? devices.keySet() : Set.of();
    }

    @Override
    public void interceptEgress(String instanceId, Consumer<VirtualPacket> callback) {
        requireVM(instanceId);
        if (callback == null) {
            egressCallbacks.remove(instanceId);
        } else {
            egressCallbacks.put(instanceId, callback);
        }
    }

    @Override
    public void deliverPacket(String instanceId, VirtualPacket packet) {
        MockVirtualMachine vm = vms.get(instanceId);
        if (vm == null || vm.getStatus() != VMStatus.RUNNING) {
            throw new VMMException(
                    "VM not found or not RUNNING: " + instanceId, false);
        }
        Consumer<VirtualPacket> callback = egressCallbacks.get(instanceId);
        if (callback != null) {
            callback.accept(packet);
        }
    }

    /**
     * Test helper: fires the registered egress callback for the given instance,
     * simulating a packet sent by that VM.
     *
     * @throws VMMException if the instance is not known
     */
    public void simulateEgress(String instanceId, VirtualPacket packet) {
        requireVM(instanceId);
        Consumer<VirtualPacket> callback = egressCallbacks.get(instanceId);
        if (callback != null) {
            callback.accept(packet);
        }
    }

    private MockVirtualMachine requireVM(String instanceId) {
        MockVirtualMachine vm = vms.get(instanceId);
        if (vm == null) {
            throw new VMMException("VM not found: " + instanceId, false);
        }
        return vm;
    }
}
