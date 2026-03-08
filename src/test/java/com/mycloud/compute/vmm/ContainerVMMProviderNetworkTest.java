package com.mycloud.compute.vmm;

import net.jqwik.api.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property-based and unit tests for {@link ContainerVMMProvider} network device management.
 *
 * <p>Covers:
 * <ul>
 *   <li>Property 9: Network device attach/detach round trip (Req 10.3, 10.4, 10.5, 10.6)</li>
 *   <li>Unit: type-check rejection (Req 10.2)</li>
 *   <li>Unit: unknown instanceId on detachNetworkDevice (Req 10.7)</li>
 *   <li>Unit: CLI "network connect" issued when VM is RUNNING (Req 10.3)</li>
 *   <li>Unit: no CLI "network connect" when VM is NOT running (Req 10.4)</li>
 *   <li>Unit: CLI "network disconnect" issued when VM is RUNNING (Req 10.5)</li>
 * </ul>
 */
class ContainerVMMProviderNetworkTest {

    // =========================================================================
    // Stub CLIExecutor — records every command for assertion
    // =========================================================================

    static class RecordingCLIExecutor extends CLIExecutor {
        private final List<List<String>> commands = new ArrayList<>();

        RecordingCLIExecutor() { super(new ContainerRuntimeConfig("finch", 30)); }

        @Override
        String execute(String... args) throws VMMException {
            commands.add(Arrays.asList(args));
            return "";
        }

        List<List<String>> getCommands() { return commands; }

        void clear() { commands.clear(); }
    }

    // =========================================================================
    // Property 9: Network device attach/detach round trip
    // Feature: container-runtime-provider, Property 9: Network device attach/detach round trip
    // =========================================================================

    /**
     * For any registered VM and any ContainerVirtualNetworkDevice:
     * <ol>
     *   <li>Attaching the device makes {@code isAttached()} return {@code true} and the device
     *       appears in the registry.</li>
     *   <li>Subsequently detaching the same device makes {@code isAttached()} return {@code false}
     *       and the device no longer appears in the registry.</li>
     * </ol>
     *
     * <p><b>Validates: Requirements 10.3, 10.4, 10.5, 10.6</b>
     */
    @Property(tries = 100)
    void networkDeviceAttachDetachRoundTrip(
            @ForAll("instanceIds") String instanceId,
            @ForAll("deviceIds") String deviceId,
            @ForAll("macAddresses") String macAddress) {

        // Feature: container-runtime-provider, Property 9: Network device attach/detach round trip
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        // Register the VM (status starts as STOPPED)
        provider.createVM(instanceId, 2, 1024, "ubuntu:latest");

        ContainerVirtualNetworkDevice device = new ContainerVirtualNetworkDevice(deviceId, macAddress);

        // --- Attach phase ---
        provider.attachNetworkDevice(instanceId, device);

        assertTrue(device.isAttached(),
                "isAttached() must return true after attachNetworkDevice");

        Map<String, ContainerVirtualNetworkDevice> devicesAfterAttach =
                provider.getAttachedNetworkDevices(instanceId);
        assertTrue(devicesAfterAttach.containsKey(deviceId),
                "Device must appear in the registry after attachNetworkDevice; registry: "
                        + devicesAfterAttach.keySet());

        // --- Detach phase ---
        provider.detachNetworkDevice(instanceId, deviceId);

        assertFalse(device.isAttached(),
                "isAttached() must return false after detachNetworkDevice");

        Map<String, ContainerVirtualNetworkDevice> devicesAfterDetach =
                provider.getAttachedNetworkDevices(instanceId);
        assertFalse(devicesAfterDetach.containsKey(deviceId),
                "Device must no longer appear in the registry after detachNetworkDevice; registry: "
                        + devicesAfterDetach.keySet());
    }

    // =========================================================================
    // Unit test: type-check rejection (Req 10.2)
    // =========================================================================

    /**
     * Passing a non-ContainerVirtualNetworkDevice to attachNetworkDevice must throw a terminal VMMException.
     *
     * <p><b>Validates: Requirement 10.2</b>
     */
    @Test
    void attachNetworkDeviceRejectsNonContainerVirtualNetworkDevice() {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        VirtualNetworkDevice wrongType = new MockVirtualNetworkDevice("mock-net-1", "aa:bb:cc:dd:ee:ff");

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.attachNetworkDevice("any-instance", wrongType),
                "attachNetworkDevice must throw VMMException for non-ContainerVirtualNetworkDevice");

        assertFalse(ex.isTransient(),
                "Type-check rejection must be a terminal (non-transient) VMMException");
    }

    // =========================================================================
    // Unit test: unknown instanceId on detachNetworkDevice (Req 10.7)
    // =========================================================================

    /**
     * Calling detachNetworkDevice on an instanceId that has no network registry entry
     * must throw a terminal VMMException.
     *
     * <p><b>Validates: Requirement 10.7</b>
     */
    @Test
    void detachNetworkDeviceOnUnknownInstanceIdThrowsTerminalException() {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.detachNetworkDevice("ghost-instance", "some-device"),
                "detachNetworkDevice on a completely unknown instanceId must throw VMMException");

        assertFalse(ex.isTransient(),
                "Unknown instanceId error must be a terminal (non-transient) VMMException");
    }

    // =========================================================================
    // Unit test: CLI "network connect" when VM is RUNNING (Req 10.3)
    // =========================================================================

    /**
     * When the VM is RUNNING and attachNetworkDevice is called, the CLI must execute
     * "network connect {@code <deviceId>} {@code <instanceId>}".
     *
     * <p><b>Validates: Requirement 10.3</b>
     */
    @Test
    void attachNetworkDeviceIssuesNetworkConnectWhenRunning() {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        String instanceId = "vm-running-1";
        String deviceId = "net-device-1";

        provider.createVM(instanceId, 2, 1024, "ubuntu:latest");
        provider.startVM(instanceId);  // transitions to RUNNING

        recorder.clear();  // discard create/start commands

        ContainerVirtualNetworkDevice device = new ContainerVirtualNetworkDevice(deviceId, "aa:bb:cc:dd:ee:01");
        provider.attachNetworkDevice(instanceId, device);

        List<List<String>> cmds = recorder.getCommands();
        assertFalse(cmds.isEmpty(), "Expected at least one CLI command after attachNetworkDevice on RUNNING VM");

        List<String> lastCmd = cmds.get(cmds.size() - 1);
        assertEquals(List.of("network", "connect", deviceId, instanceId), lastCmd,
                "CLI must execute [network, connect, <deviceId>, <instanceId>] when VM is RUNNING");
    }

    // =========================================================================
    // Unit test: no CLI "network connect" when VM is NOT running (Req 10.4)
    // =========================================================================

    /**
     * When the VM is NOT running (STOPPED) and attachNetworkDevice is called, no
     * "network connect" command should be issued.
     *
     * <p><b>Validates: Requirement 10.4</b>
     */
    @Test
    void attachNetworkDeviceDoesNotIssueNetworkConnectWhenStopped() {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        String instanceId = "vm-stopped-1";
        String deviceId = "net-device-2";

        provider.createVM(instanceId, 2, 1024, "ubuntu:latest");  // status = STOPPED

        recorder.clear();  // discard create command

        ContainerVirtualNetworkDevice device = new ContainerVirtualNetworkDevice(deviceId, "aa:bb:cc:dd:ee:02");
        provider.attachNetworkDevice(instanceId, device);

        boolean networkConnectIssued = recorder.getCommands().stream()
                .anyMatch(cmd -> cmd.size() >= 2
                        && "network".equals(cmd.get(0))
                        && "connect".equals(cmd.get(1)));

        assertFalse(networkConnectIssued,
                "No 'network connect' command should be issued when VM is STOPPED");
    }

    // =========================================================================
    // Unit test: CLI "network disconnect" when VM is RUNNING (Req 10.5)
    // =========================================================================

    /**
     * When the VM is RUNNING and detachNetworkDevice is called, the CLI must execute
     * "network disconnect {@code <deviceId>} {@code <instanceId>}".
     *
     * <p><b>Validates: Requirement 10.5</b>
     */
    @Test
    void detachNetworkDeviceIssuesNetworkDisconnectWhenRunning() {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        String instanceId = "vm-running-2";
        String deviceId = "net-device-3";

        provider.createVM(instanceId, 2, 1024, "ubuntu:latest");
        provider.startVM(instanceId);  // transitions to RUNNING

        ContainerVirtualNetworkDevice device = new ContainerVirtualNetworkDevice(deviceId, "aa:bb:cc:dd:ee:03");
        provider.attachNetworkDevice(instanceId, device);

        recorder.clear();  // discard all prior commands

        provider.detachNetworkDevice(instanceId, deviceId);

        List<List<String>> cmds = recorder.getCommands();
        assertFalse(cmds.isEmpty(), "Expected at least one CLI command after detachNetworkDevice on RUNNING VM");

        List<String> lastCmd = cmds.get(cmds.size() - 1);
        assertEquals(List.of("network", "disconnect", deviceId, instanceId), lastCmd,
                "CLI must execute [network, disconnect, <deviceId>, <instanceId>] when VM is RUNNING");
    }

    // =========================================================================
    // Arbitrary providers
    // =========================================================================

    @Provide
    Arbitrary<String> instanceIds() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(20);
    }

    @Provide
    Arbitrary<String> deviceIds() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(20);
    }

    @Provide
    Arbitrary<String> macAddresses() {
        return Arbitraries.strings()
                .withCharRange('a', 'f')
                .ofLength(2)
                .map(h -> h + ":bb:cc:dd:ee:ff");
    }
}
