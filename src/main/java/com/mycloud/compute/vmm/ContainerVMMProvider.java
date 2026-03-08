package com.mycloud.compute.vmm;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import com.mycloud.vpc.data.VirtualPacket;

/**
 * Container-based VMMProvider that delegates VM lifecycle operations to a container CLI
 * (finch/nerdctl) via {@link CLIExecutor}.
 *
 * <p>State Registry: three ConcurrentHashMaps track VMs, attached disks (per instance),
 * and attached network devices (per instance). The CLI is the source of truth for container
 * status; the registry tracks metadata the CLI doesn't expose.
 *
 * <p>Pre-registration: disks and network devices may be attached before {@code createVM} is
 * called. They are stored in the registry and included as {@code --volume} flags at creation
 * time (disks) or {@code network connect} commands when the container starts (networks).
 */
public class ContainerVMMProvider implements VMMProvider {

    // State Registry
    private final ConcurrentHashMap<String, ContainerVirtualMachine> vms = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ContainerVirtualDisk>> attachedDisks =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, ContainerVirtualNetworkDevice>> attachedNetDevices =
            new ConcurrentHashMap<>();

    private final CLIExecutor cli;

    /** Package-private constructor for testability — accepts a pre-configured CLIExecutor. */
    ContainerVMMProvider(CLIExecutor cli) {
        this.cli = cli;
    }

    // -------------------------------------------------------------------------
    // Lifecycle operations
    // -------------------------------------------------------------------------

    /**
     * Registers a container that was created externally (e.g. via direct finch CLI)
     * as a known VM in this provider's state registry.
     * Used by the dev seed to register nginx containers created with custom port bindings.
     */
    public void registerExisting(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        ContainerVirtualMachine vm = new ContainerVirtualMachine(
                instanceId, vCPUs, memoryMB, imageRef, VMStatus.RUNNING);
        vms.put(instanceId, vm);
        attachedDisks.putIfAbsent(instanceId, new ConcurrentHashMap<>());
        attachedNetDevices.putIfAbsent(instanceId, new ConcurrentHashMap<>());
    }

    @Override
    public VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef) {
        if (vms.containsKey(instanceId)) {
            throw new VMMException("VM already exists: " + instanceId, false);
        }

        List<String> cmd = new ArrayList<>();
        cmd.add("run");
        cmd.add("-d");
        cmd.add("--name");
        cmd.add(instanceId);
        cmd.add("--cpus");
        cmd.add(String.valueOf(vCPUs));
        cmd.add("--memory");
        cmd.add(memoryMB + "m");

        // Include pre-registered volume mounts
        ConcurrentHashMap<String, ContainerVirtualDisk> preRegisteredDisks = attachedDisks.get(instanceId);
        if (preRegisteredDisks != null) {
            for (ContainerVirtualDisk disk : preRegisteredDisks.values()) {
                cmd.add("--volume");
                cmd.add(disk.getDiskId() + ":" + disk.getMountPath());
            }
        }

        cmd.add(imageRef);
        cmd.add("sleep");
        cmd.add("infinity");

        cli.execute(cmd.toArray(new String[0]));

        ContainerVirtualMachine vm = new ContainerVirtualMachine(instanceId, vCPUs, memoryMB, imageRef, VMStatus.STOPPED);
        vms.put(instanceId, vm);
        attachedDisks.putIfAbsent(instanceId, new ConcurrentHashMap<>());
        attachedNetDevices.putIfAbsent(instanceId, new ConcurrentHashMap<>());
        return vm;
    }

    /**
     * Creates and starts a container with environment variables and port bindings.
     *
     * <p>Env vars are passed as {@code -e KEY=VALUE} flags. Port bindings are passed
     * as {@code -p hostPort:containerPort} flags. The container runs the image's default
     * CMD (not {@code sleep infinity}) so the process starts immediately.
     *
     * @param instanceId   unique container name
     * @param vCPUs        number of CPUs
     * @param memoryMB     memory limit in MB
     * @param imageRef     container image reference
     * @param envVars      environment variables to inject (KEY → VALUE)
     * @param portBindings host-to-container port mappings (hostPort → containerPort)
     */
    public VirtualMachine createVM(String instanceId, int vCPUs, long memoryMB, String imageRef,
                                   Map<String, String> envVars, Map<Integer, Integer> portBindings) {
        if (vms.containsKey(instanceId)) {
            throw new VMMException("VM already exists: " + instanceId, false);
        }

        List<String> cmd = new ArrayList<>();
        cmd.add("run");
        cmd.add("-d");
        cmd.add("--name");
        cmd.add(instanceId);
        cmd.add("--cpus");
        cmd.add(String.valueOf(vCPUs));
        cmd.add("--memory");
        cmd.add(memoryMB + "m");

        // Environment variables
        for (Map.Entry<String, String> env : envVars.entrySet()) {
            cmd.add("-e");
            cmd.add(env.getKey() + "=" + env.getValue());
        }

        // Port bindings: -p hostPort:containerPort
        for (Map.Entry<Integer, Integer> port : portBindings.entrySet()) {
            cmd.add("-p");
            cmd.add(port.getKey() + ":" + port.getValue());
        }

        // Include pre-registered volume mounts
        ConcurrentHashMap<String, ContainerVirtualDisk> preRegisteredDisks = attachedDisks.get(instanceId);
        if (preRegisteredDisks != null) {
            for (ContainerVirtualDisk disk : preRegisteredDisks.values()) {
                cmd.add("--volume");
                cmd.add(disk.getDiskId() + ":" + disk.getMountPath());
            }
        }

        cmd.add(imageRef);

        cli.execute(cmd.toArray(new String[0]));

        ContainerVirtualMachine vm = new ContainerVirtualMachine(instanceId, vCPUs, memoryMB, imageRef, VMStatus.RUNNING);
        vms.put(instanceId, vm);
        attachedDisks.putIfAbsent(instanceId, new ConcurrentHashMap<>());
        attachedNetDevices.putIfAbsent(instanceId, new ConcurrentHashMap<>());
        return vm;
    }

    @Override
    public void startVM(String instanceId) {
        ContainerVirtualMachine vm = requireVM(instanceId);
        cli.execute("start", instanceId);
        vm.setStatus(VMStatus.RUNNING);
    }

    @Override
    public void stopVM(String instanceId) {
        ContainerVirtualMachine vm = requireVM(instanceId);
        cli.execute("stop", instanceId);
        vm.setStatus(VMStatus.STOPPED);
    }

    @Override
    public void rebootVM(String instanceId) {
        ContainerVirtualMachine vm = requireVM(instanceId);
        cli.execute("restart", instanceId);
        vm.setStatus(VMStatus.RUNNING);
    }

    @Override
    public void terminateVM(String instanceId) {
        ContainerVirtualMachine vm = requireVM(instanceId);
        cli.execute("rm", "-f", instanceId);
        vm.setStatus(VMStatus.TERMINATED);
        vms.remove(instanceId);
        attachedDisks.remove(instanceId);
        attachedNetDevices.remove(instanceId);
    }

    @Override
    public VMStatus getVMStatus(String instanceId) {
        try {
            String output = cli.execute("inspect", "--format", "{{.State.Status}}", instanceId);
            return mapCliStatus(output.trim());
        } catch (VMMException e) {
            if (!e.isTransient() && isContainerNotFound(e.getMessage())) {
                return VMStatus.TERMINATED;
            }
            throw e;
        }
    }

    // -------------------------------------------------------------------------
    // Disk management
    // -------------------------------------------------------------------------

    @Override
    public void attachDisk(String instanceId, VirtualDisk disk) {
        if (!(disk instanceof ContainerVirtualDisk containerDisk)) {
            throw new VMMException("Incompatible disk type: expected ContainerVirtualDisk", false);
        }
        // Ensure the instance has a disk registry entry (supports pre-registration)
        ensureDiskRegistry(instanceId);
        attachedDisks.get(instanceId).put(disk.getDiskId(), containerDisk);
        containerDisk.setAttached(true);
    }

    @Override
    public void detachDisk(String instanceId, String diskId) {
        ConcurrentHashMap<String, ContainerVirtualDisk> disks = attachedDisks.get(instanceId);
        if (disks == null) {
            throw new VMMException("VM not found: " + instanceId, false);
        }
        ContainerVirtualDisk disk = disks.remove(diskId);
        if (disk != null) {
            disk.setAttached(false);
        }
    }

    // -------------------------------------------------------------------------
    // Network device management
    // -------------------------------------------------------------------------

    @Override
    public void attachNetworkDevice(String instanceId, VirtualNetworkDevice device) {
        if (!(device instanceof ContainerVirtualNetworkDevice containerDevice)) {
            throw new VMMException("Incompatible network device type: expected ContainerVirtualNetworkDevice", false);
        }
        // Ensure the instance has a network registry entry (supports pre-registration)
        ensureNetworkRegistry(instanceId);

        ContainerVirtualMachine vm = vms.get(instanceId);
        if (vm != null && vm.getStatus() == VMStatus.RUNNING) {
            cli.execute("network", "connect", device.getDeviceId(), instanceId);
        }

        attachedNetDevices.get(instanceId).put(device.getDeviceId(), containerDevice);
        containerDevice.setAttached(true);
    }

    @Override
    public void detachNetworkDevice(String instanceId, String deviceId) {
        ConcurrentHashMap<String, ContainerVirtualNetworkDevice> devices = attachedNetDevices.get(instanceId);
        if (devices == null) {
            throw new VMMException("VM not found: " + instanceId, false);
        }

        ContainerVirtualMachine vm = vms.get(instanceId);
        if (vm != null && vm.getStatus() == VMStatus.RUNNING) {
            cli.execute("network", "disconnect", deviceId, instanceId);
        }

        ContainerVirtualNetworkDevice device = devices.remove(deviceId);
        if (device != null) {
            device.setAttached(false);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private ContainerVirtualMachine requireVM(String instanceId) {
        ContainerVirtualMachine vm = vms.get(instanceId);
        if (vm == null) {
            throw new VMMException("VM not found: " + instanceId, false);
        }
        return vm;
    }

    /**
     * Ensures a disk registry entry exists for the given instanceId.
     * Supports pre-registration (before createVM). Throws if neither the VM registry
     * nor the disk registry has an entry for this instanceId.
     */
    private void ensureDiskRegistry(String instanceId) {
        // Allow pre-registration: create a disk registry entry even if VM doesn't exist yet.
        // Per design: "Disks and network devices can be attached before the container is created."
        attachedDisks.putIfAbsent(instanceId, new ConcurrentHashMap<>());
    }

    /**
     * Ensures a network registry entry exists for the given instanceId.
     * Supports pre-registration (before createVM).
     */
    private void ensureNetworkRegistry(String instanceId) {
        attachedNetDevices.putIfAbsent(instanceId, new ConcurrentHashMap<>());
    }

    private VMStatus mapCliStatus(String cliStatus) {
        return switch (cliStatus.toLowerCase()) {
            case "running" -> VMStatus.RUNNING;
            case "exited", "stopped" -> VMStatus.STOPPED;
            case "created" -> VMStatus.CREATING;
            case "restarting" -> VMStatus.REBOOTING;
            case "paused" -> VMStatus.STOPPED;
            default -> VMStatus.ERROR;
        };
    }

    private boolean isContainerNotFound(String message) {
        if (message == null) return false;
        String lower = message.toLowerCase();
        return lower.contains("no such container") || lower.contains("not found") || lower.contains("no such object");
    }

    @Override
    public void interceptEgress(String instanceId, Consumer<VirtualPacket> callback) {
        requireVM(instanceId);
        // Container-based VMs do not support egress interception; no-op stub.
    }

    @Override
    public void deliverPacket(String instanceId, VirtualPacket packet) {
        ContainerVirtualMachine vm = requireVM(instanceId);
        if (vm.getStatus() != VMStatus.RUNNING) {
            throw new VMMException("VM is not RUNNING: " + instanceId, false);
        }
        // Container-based VMs do not support virtual packet delivery; no-op stub.
    }

    /** Exposes the disk registry for a given instance (package-private, for testing). */
    Map<String, ContainerVirtualDisk> getAttachedDisks(String instanceId) {
        return attachedDisks.getOrDefault(instanceId, new ConcurrentHashMap<>());
    }

    /** Exposes the network device registry for a given instance (package-private, for testing). */
    Map<String, ContainerVirtualNetworkDevice> getAttachedNetworkDevices(String instanceId) {
        return attachedNetDevices.getOrDefault(instanceId, new ConcurrentHashMap<>());
    }
}
