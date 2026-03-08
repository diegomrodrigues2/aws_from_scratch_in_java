package com.mycloud.compute.vmm;

import net.jqwik.api.*;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property-based tests for {@link ContainerVMMProvider} lifecycle operations.
 *
 * <p>Covers:
 * <ul>
 *   <li>Property 3: Lifecycle command construction (Req 3.1, 4.1, 5.1, 6.1, 7.1)</li>
 *   <li>Property 4: Lifecycle state transitions in registry (Req 3.2, 4.2, 5.2, 6.2, 7.2)</li>
 *   <li>Property 5: Terminate removes VM and all associated resources (Req 7.2, 7.3)</li>
 *   <li>Property 10: Pre-registered volumes included in create command (Req 3.5)</li>
 *   <li>Property 11: Transient CLI errors propagate as transient VMMExceptions (Req 3.4, 8.8)</li>
 * </ul>
 */
class ContainerVMMProviderLifecycleTest {

    // =========================================================================
    // Stub CLIExecutors
    // =========================================================================

    /**
     * A CLIExecutor that records every command passed to execute() and returns an empty string.
     * Extends CLIExecutor (which must be non-final) using a dummy config that will never
     * actually start a real process.
     */
    static class RecordingCLIExecutor extends CLIExecutor {

        private final List<List<String>> recordedCommands = new ArrayList<>();

        RecordingCLIExecutor() {
            super(new ContainerRuntimeConfig("finch", 30));
        }

        @Override
        String execute(String... args) throws VMMException {
            recordedCommands.add(Arrays.asList(args));
            return "";
        }

        List<List<String>> getRecordedCommands() {
            return recordedCommands;
        }

        /** Returns the last recorded command, or null if none. */
        List<String> lastCommand() {
            if (recordedCommands.isEmpty()) return null;
            return recordedCommands.get(recordedCommands.size() - 1);
        }

        void clear() {
            recordedCommands.clear();
        }
    }

    /**
     * A CLIExecutor that always throws a transient VMMException.
     */
    static class ThrowingCLIExecutor extends CLIExecutor {

        ThrowingCLIExecutor() {
            super(new ContainerRuntimeConfig("finch", 30));
        }

        @Override
        String execute(String... args) throws VMMException {
            throw new VMMException("Simulated transient CLI error", true);
        }
    }

    // =========================================================================
    // Property 3: Lifecycle command construction
    // Feature: container-runtime-provider, Property 3: Lifecycle command construction
    // =========================================================================

    /**
     * For any valid instanceId, vCPUs, memoryMB, and imageRef, the CLI command constructed
     * by createVM should match:
     * {@code run -d --name <instanceId> --cpus <vCPUs> --memory <memoryMB>m <imageRef> sleep infinity}
     *
     * <p><b>Validates: Requirements 3.1, 4.1, 5.1, 6.1, 7.1</b>
     */
    @Property(tries = 100)
    void createVMCommandMatchesExpectedFormat(
            @ForAll("instanceIds") String instanceId,
            @ForAll @IntRange(min = 1, max = 64) int vCPUs,
            @ForAll @LongRange(min = 128, max = 262144) long memoryMB,
            @ForAll("imageRefs") String imageRef) {

        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        provider.createVM(instanceId, vCPUs, memoryMB, imageRef);

        List<String> cmd = recorder.lastCommand();
        assertNotNull(cmd, "createVM must execute a CLI command");

        // Expected: run -d --name <instanceId> --cpus <vCPUs> --memory <memoryMB>m <imageRef> sleep infinity
        assertEquals("run", cmd.get(0));
        assertEquals("-d", cmd.get(1));
        assertEquals("--name", cmd.get(2));
        assertEquals(instanceId, cmd.get(3));
        assertEquals("--cpus", cmd.get(4));
        assertEquals(String.valueOf(vCPUs), cmd.get(5));
        assertEquals("--memory", cmd.get(6));
        assertEquals(memoryMB + "m", cmd.get(7));

        // imageRef and "sleep infinity" come after any --volume flags
        int imageIdx = cmd.size() - 3;
        assertEquals(imageRef, cmd.get(imageIdx));
        assertEquals("sleep", cmd.get(imageIdx + 1));
        assertEquals("infinity", cmd.get(imageIdx + 2));
    }

    /**
     * startVM should execute: {@code start <instanceId>}
     *
     * <p><b>Validates: Requirement 4.1</b>
     */
    @Property(tries = 100)
    void startVMCommandMatchesExpectedFormat(@ForAll("instanceIds") String instanceId) {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        // Pre-register the VM
        provider.createVM(instanceId, 1, 512, "ubuntu:latest");
        recorder.clear();

        provider.startVM(instanceId);

        List<String> cmd = recorder.lastCommand();
        assertNotNull(cmd);
        assertEquals(List.of("start", instanceId), cmd);
    }

    /**
     * stopVM should execute: {@code stop <instanceId>}
     *
     * <p><b>Validates: Requirement 5.1</b>
     */
    @Property(tries = 100)
    void stopVMCommandMatchesExpectedFormat(@ForAll("instanceIds") String instanceId) {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        provider.createVM(instanceId, 1, 512, "ubuntu:latest");
        recorder.clear();

        provider.stopVM(instanceId);

        List<String> cmd = recorder.lastCommand();
        assertNotNull(cmd);
        assertEquals(List.of("stop", instanceId), cmd);
    }

    /**
     * rebootVM should execute: {@code restart <instanceId>}
     *
     * <p><b>Validates: Requirement 6.1</b>
     */
    @Property(tries = 100)
    void rebootVMCommandMatchesExpectedFormat(@ForAll("instanceIds") String instanceId) {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        provider.createVM(instanceId, 1, 512, "ubuntu:latest");
        recorder.clear();

        provider.rebootVM(instanceId);

        List<String> cmd = recorder.lastCommand();
        assertNotNull(cmd);
        assertEquals(List.of("restart", instanceId), cmd);
    }

    /**
     * terminateVM should execute: {@code rm -f <instanceId>}
     *
     * <p><b>Validates: Requirement 7.1</b>
     */
    @Property(tries = 100)
    void terminateVMCommandMatchesExpectedFormat(@ForAll("instanceIds") String instanceId) {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        provider.createVM(instanceId, 1, 512, "ubuntu:latest");
        recorder.clear();

        provider.terminateVM(instanceId);

        List<String> cmd = recorder.lastCommand();
        assertNotNull(cmd);
        assertEquals(List.of("rm", "-f", instanceId), cmd);
    }

    // =========================================================================
    // Property 4: Lifecycle state transitions in registry
    // Feature: container-runtime-provider, Property 4: Lifecycle state transitions in registry
    // =========================================================================

    /**
     * For any registered VM, each lifecycle operation should update the VM's status to the
     * correct post-state in the registry.
     *
     * <p><b>Validates: Requirements 3.2, 4.2, 5.2, 6.2, 7.2</b>
     */
    @Property(tries = 100)
    void createVMSetsStatusToStopped(@ForAll("instanceIds") String instanceId) {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        VirtualMachine vm = provider.createVM(instanceId, 2, 1024, "ubuntu:latest");

        assertEquals(VMStatus.STOPPED, vm.getStatus(),
                "createVM must set VM status to STOPPED");
    }

    @Property(tries = 100)
    void startVMSetsStatusToRunning(@ForAll("instanceIds") String instanceId) {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        VirtualMachine vm = provider.createVM(instanceId, 2, 1024, "ubuntu:latest");
        provider.startVM(instanceId);

        assertEquals(VMStatus.RUNNING, vm.getStatus(),
                "startVM must set VM status to RUNNING");
    }

    @Property(tries = 100)
    void stopVMSetsStatusToStopped(@ForAll("instanceIds") String instanceId) {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        VirtualMachine vm = provider.createVM(instanceId, 2, 1024, "ubuntu:latest");
        provider.startVM(instanceId);
        provider.stopVM(instanceId);

        assertEquals(VMStatus.STOPPED, vm.getStatus(),
                "stopVM must set VM status to STOPPED");
    }

    @Property(tries = 100)
    void rebootVMSetsStatusToRunning(@ForAll("instanceIds") String instanceId) {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        VirtualMachine vm = provider.createVM(instanceId, 2, 1024, "ubuntu:latest");
        provider.rebootVM(instanceId);

        assertEquals(VMStatus.RUNNING, vm.getStatus(),
                "rebootVM must set VM status to RUNNING");
    }

    @Property(tries = 100)
    void terminateVMSetsStatusToTerminatedAndRemovesFromRegistry(
            @ForAll("instanceIds") String instanceId) {

        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        VirtualMachine vm = provider.createVM(instanceId, 2, 1024, "ubuntu:latest");
        provider.terminateVM(instanceId);

        assertEquals(VMStatus.TERMINATED, vm.getStatus(),
                "terminateVM must set VM status to TERMINATED");

        // Subsequent operations on the same instanceId must throw (VM removed from registry)
        VMMException ex = assertThrows(VMMException.class,
                () -> provider.startVM(instanceId),
                "After terminateVM, the VM must be removed from the registry");
        assertFalse(ex.isTransient(), "Unknown VM error must be terminal");
    }

    // =========================================================================
    // Property 5: Terminate removes VM and all associated resources
    // Feature: container-runtime-provider, Property 5: Terminate removes VM and all associated resources
    // =========================================================================

    /**
     * For any VM with any number of attached disks and network devices, calling terminateVM
     * should remove the VM entry, all associated disk entries, and all associated network
     * device entries from the State_Registry.
     *
     * <p><b>Validates: Requirements 7.2, 7.3</b>
     */
    @Property(tries = 100)
    void terminateRemovesAllAssociatedResources(
            @ForAll("instanceIds") String instanceId,
            @ForAll @IntRange(min = 0, max = 5) int diskCount,
            @ForAll @IntRange(min = 0, max = 5) int netDevCount) {

        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        // Create the VM
        provider.createVM(instanceId, 2, 1024, "ubuntu:latest");

        // Attach disks
        for (int i = 0; i < diskCount; i++) {
            ContainerVirtualDisk disk = new ContainerVirtualDisk("disk-" + i, 1024L * 1024 * 1024);
            provider.attachDisk(instanceId, disk);
        }

        // Attach network devices
        for (int i = 0; i < netDevCount; i++) {
            ContainerVirtualNetworkDevice dev =
                    new ContainerVirtualNetworkDevice("net-" + i, "aa:bb:cc:dd:ee:" + String.format("%02x", i));
            provider.attachNetworkDevice(instanceId, dev);
        }

        // Terminate
        provider.terminateVM(instanceId);

        // All disk and network device entries must be gone
        Map<String, ContainerVirtualDisk> remainingDisks = provider.getAttachedDisks(instanceId);
        Map<String, ContainerVirtualNetworkDevice> remainingNets = provider.getAttachedNetworkDevices(instanceId);

        assertTrue(remainingDisks.isEmpty(),
                "All disk entries must be removed after terminateVM; found: " + remainingDisks.keySet());
        assertTrue(remainingNets.isEmpty(),
                "All network device entries must be removed after terminateVM; found: " + remainingNets.keySet());

        // VM must be gone from registry (any operation throws)
        assertThrows(VMMException.class, () -> provider.startVM(instanceId),
                "VM must be removed from registry after terminateVM");
    }

    // =========================================================================
    // Property 10: Pre-registered volumes included in create command
    // Feature: container-runtime-provider, Property 10: Pre-registered volumes included in create command
    // =========================================================================

    /**
     * For any set of ContainerVirtualDisk instances attached to an instanceId before createVM
     * is called, the resulting run command should include a {@code --volume <diskId>:/mnt/<diskId>}
     * flag for each pre-registered disk.
     *
     * <p><b>Validates: Requirement 3.5</b>
     */
    @Property(tries = 100)
    void preRegisteredVolumesIncludedInCreateCommand(
            @ForAll("instanceIds") String instanceId,
            @ForAll @IntRange(min = 0, max = 5) int diskCount) {

        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        // Pre-register disks before createVM
        List<ContainerVirtualDisk> disks = new ArrayList<>();
        for (int i = 0; i < diskCount; i++) {
            ContainerVirtualDisk disk = new ContainerVirtualDisk("vol-" + i, 512L * 1024 * 1024);
            provider.attachDisk(instanceId, disk);
            disks.add(disk);
        }

        provider.createVM(instanceId, 2, 1024, "ubuntu:latest");

        List<String> cmd = recorder.lastCommand();
        assertNotNull(cmd, "createVM must produce a CLI command");

        // Verify each disk has a --volume flag in the command
        for (ContainerVirtualDisk disk : disks) {
            String expectedVolumeArg = disk.getDiskId() + ":" + disk.getMountPath();
            boolean found = false;
            for (int i = 0; i < cmd.size() - 1; i++) {
                if ("--volume".equals(cmd.get(i)) && expectedVolumeArg.equals(cmd.get(i + 1))) {
                    found = true;
                    break;
                }
            }
            assertTrue(found,
                    "Command must contain --volume " + expectedVolumeArg + " for disk " + disk.getDiskId()
                            + ". Actual command: " + cmd);
        }

        // The number of --volume flags must equal the number of pre-registered disks
        long volumeFlagCount = cmd.stream().filter("--volume"::equals).count();
        assertEquals(diskCount, volumeFlagCount,
                "Number of --volume flags must equal number of pre-registered disks");
    }

    // =========================================================================
    // Property 11: Transient CLI errors propagate as transient VMMExceptions
    // Feature: container-runtime-provider, Property 11: Transient CLI errors propagate as transient VMMExceptions
    // =========================================================================

    /**
     * For any VMMProvider operation, when the underlying CLIExecutor throws a VMMException
     * with isTransient() returning true, the provider should propagate a VMMException that
     * also has isTransient() returning true.
     *
     * <p><b>Validates: Requirements 3.4, 8.8</b>
     */
    @Property(tries = 100)
    void createVMPropagatesTransientCLIError(
            @ForAll("instanceIds") String instanceId,
            @ForAll @IntRange(min = 1, max = 64) int vCPUs,
            @ForAll @LongRange(min = 128, max = 262144) long memoryMB,
            @ForAll("imageRefs") String imageRef) {

        ThrowingCLIExecutor thrower = new ThrowingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(thrower);

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.createVM(instanceId, vCPUs, memoryMB, imageRef));
        assertTrue(ex.isTransient(),
                "createVM must propagate transient VMMException when CLI throws transient error");
    }

    @Property(tries = 100)
    void startVMPropagatesTransientCLIError(@ForAll("instanceIds") String instanceId) {
        RecordingThenThrowingCLIExecutor hybrid = new RecordingThenThrowingCLIExecutor(1);
        ContainerVMMProvider hybridProvider = new ContainerVMMProvider(hybrid);
        hybridProvider.createVM(instanceId, 1, 512, "ubuntu:latest");

        VMMException ex = assertThrows(VMMException.class,
                () -> hybridProvider.startVM(instanceId));
        assertTrue(ex.isTransient(),
                "startVM must propagate transient VMMException when CLI throws transient error");
    }

    @Property(tries = 100)
    void stopVMPropagatesTransientCLIError(@ForAll("instanceIds") String instanceId) {
        RecordingThenThrowingCLIExecutor hybrid = new RecordingThenThrowingCLIExecutor(1);
        ContainerVMMProvider provider = new ContainerVMMProvider(hybrid);
        provider.createVM(instanceId, 1, 512, "ubuntu:latest");

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.stopVM(instanceId));
        assertTrue(ex.isTransient(),
                "stopVM must propagate transient VMMException when CLI throws transient error");
    }

    @Property(tries = 100)
    void rebootVMPropagatesTransientCLIError(@ForAll("instanceIds") String instanceId) {
        RecordingThenThrowingCLIExecutor hybrid = new RecordingThenThrowingCLIExecutor(1);
        ContainerVMMProvider provider = new ContainerVMMProvider(hybrid);
        provider.createVM(instanceId, 1, 512, "ubuntu:latest");

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.rebootVM(instanceId));
        assertTrue(ex.isTransient(),
                "rebootVM must propagate transient VMMException when CLI throws transient error");
    }

    @Property(tries = 100)
    void terminateVMPropagatesTransientCLIError(@ForAll("instanceIds") String instanceId) {
        RecordingThenThrowingCLIExecutor hybrid = new RecordingThenThrowingCLIExecutor(1);
        ContainerVMMProvider provider = new ContainerVMMProvider(hybrid);
        provider.createVM(instanceId, 1, 512, "ubuntu:latest");

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.terminateVM(instanceId));
        assertTrue(ex.isTransient(),
                "terminateVM must propagate transient VMMException when CLI throws transient error");
    }

    @Property(tries = 100)
    void getVMStatusPropagatesTransientCLIError(@ForAll("instanceIds") String instanceId) {
        ThrowingCLIExecutor thrower = new ThrowingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(thrower);

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.getVMStatus(instanceId));
        assertTrue(ex.isTransient(),
                "getVMStatus must propagate transient VMMException when CLI throws transient error");
    }

    // =========================================================================
    // Helper: executor that records the first N calls, then throws transient errors
    // =========================================================================

    static class RecordingThenThrowingCLIExecutor extends CLIExecutor {

        private final int recordCount;
        private int callCount = 0;

        RecordingThenThrowingCLIExecutor(int recordCount) {
            super(new ContainerRuntimeConfig("finch", 30));
            this.recordCount = recordCount;
        }

        @Override
        String execute(String... args) throws VMMException {
            callCount++;
            if (callCount <= recordCount) {
                return "";
            }
            throw new VMMException("Simulated transient CLI error", true);
        }
    }

    // =========================================================================
    // Arbitrary providers
    // =========================================================================

    /**
     * Generates valid container instance IDs: alphanumeric strings of 1–20 characters,
     * starting with a letter (container names must start with a letter or digit, no spaces).
     */
    @Provide
    Arbitrary<String> instanceIds() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(20);
    }

    /**
     * Generates valid image references: alphanumeric strings optionally with a colon tag.
     */
    @Provide
    Arbitrary<String> imageRefs() {
        Arbitrary<String> name = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(15);
        Arbitrary<String> tag = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(10);
        return Combinators.combine(name, tag).as((n, t) -> n + ":" + t);
    }
}
