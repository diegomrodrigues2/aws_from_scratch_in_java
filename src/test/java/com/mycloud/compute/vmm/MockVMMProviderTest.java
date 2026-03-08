package com.mycloud.compute.vmm;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link MockVMMProvider} and {@link MockVMMProviderFactory}.
 * Requirements: 4.4, 4.5, 4.6
 */
class MockVMMProviderTest {

    private MockVMMProviderFactory factory;
    private VMMProvider provider;

    @BeforeEach
    void setUp() {
        factory = new MockVMMProviderFactory();
        provider = factory.createProvider();
    }

    // ── Factory ───────────────────────────────────────────────────────────────

    @Test
    void factory_createProvider_returnsNonNull() {
        assertNotNull(provider);
    }

    @Test
    void factory_createDisk_returnsVirtualDisk() {
        VirtualDisk disk = factory.createDisk("disk-1", 10_737_418_240L);
        assertNotNull(disk);
        assertEquals("disk-1", disk.getDiskId());
        assertEquals(10_737_418_240L, disk.getSizeBytes());
        assertFalse(disk.isAttached());
    }

    @Test
    void factory_createNetworkDevice_returnsVirtualNetworkDevice() {
        VirtualNetworkDevice device = factory.createNetworkDevice("eni-1", "02:00:00:00:00:01");
        assertNotNull(device);
        assertEquals("eni-1", device.getDeviceId());
        assertEquals("02:00:00:00:00:01", device.getMacAddress());
        assertFalse(device.isAttached());
    }

    // ── Full lifecycle: createVM → startVM → stopVM → terminateVM ─────────────

    @Test
    void lifecycle_createVM_returnsVMWithCorrectAttributes() {
        var vm = provider.createVM("i-001", 4, 8192L, "ami-abc123");

        assertNotNull(vm);
        assertEquals("i-001", vm.getInstanceId());
        assertEquals(4, vm.getVCPUs());
        assertEquals(8192L, vm.getMemoryMB());
        assertEquals("ami-abc123", vm.getImageRef());
        assertEquals(VMStatus.STOPPED, vm.getStatus());
    }

    @Test
    void lifecycle_startVM_transitionsToRunning() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        provider.startVM("i-001");

        assertEquals(VMStatus.RUNNING, provider.getVMStatus("i-001"));
    }

    @Test
    void lifecycle_stopVM_transitionsToStopped() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        provider.startVM("i-001");
        provider.stopVM("i-001");

        assertEquals(VMStatus.STOPPED, provider.getVMStatus("i-001"));
    }

    @Test
    void lifecycle_rebootVM_returnsToRunning() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        provider.startVM("i-001");
        provider.rebootVM("i-001");

        assertEquals(VMStatus.RUNNING, provider.getVMStatus("i-001"));
    }

    @Test
    void lifecycle_terminateVM_removesVM() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        provider.startVM("i-001");
        provider.terminateVM("i-001");

        // After termination, getVMStatus returns TERMINATED (VM no longer tracked)
        assertEquals(VMStatus.TERMINATED, provider.getVMStatus("i-001"));
    }

    @Test
    void lifecycle_fullCycle_createStartStopTerminate() {
        provider.createVM("i-full", 4, 8192L, "ami-full");
        assertEquals(VMStatus.STOPPED, provider.getVMStatus("i-full"));

        provider.startVM("i-full");
        assertEquals(VMStatus.RUNNING, provider.getVMStatus("i-full"));

        provider.stopVM("i-full");
        assertEquals(VMStatus.STOPPED, provider.getVMStatus("i-full"));

        provider.terminateVM("i-full");
        assertEquals(VMStatus.TERMINATED, provider.getVMStatus("i-full"));
    }

    // ── Disk attach/detach ────────────────────────────────────────────────────

    @Test
    void attachDisk_marksDisksAsAttached() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        VirtualDisk disk = factory.createDisk("disk-1", 1_073_741_824L);

        assertFalse(disk.isAttached());
        provider.attachDisk("i-001", disk);
        assertTrue(disk.isAttached());
    }

    @Test
    void attachDisk_diskAppearsInAttachedSet() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        VirtualDisk disk = factory.createDisk("disk-1", 1_073_741_824L);
        provider.attachDisk("i-001", disk);

        MockVMMProvider mockProvider = (MockVMMProvider) provider;
        assertTrue(mockProvider.getAttachedDiskIds("i-001").contains("disk-1"));
    }

    @Test
    void detachDisk_marksDisksAsNotAttached() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        VirtualDisk disk = factory.createDisk("disk-1", 1_073_741_824L);
        provider.attachDisk("i-001", disk);

        provider.detachDisk("i-001", "disk-1");

        assertFalse(disk.isAttached());
        MockVMMProvider mockProvider = (MockVMMProvider) provider;
        assertFalse(mockProvider.getAttachedDiskIds("i-001").contains("disk-1"));
    }

    // ── Network device attach/detach ──────────────────────────────────────────

    @Test
    void attachNetworkDevice_marksDeviceAsAttached() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        VirtualNetworkDevice device = factory.createNetworkDevice("eni-1", "02:00:00:00:00:01");

        assertFalse(device.isAttached());
        provider.attachNetworkDevice("i-001", device);
        assertTrue(device.isAttached());
    }

    @Test
    void attachNetworkDevice_deviceAppearsInAttachedSet() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        VirtualNetworkDevice device = factory.createNetworkDevice("eni-1", "02:00:00:00:00:01");
        provider.attachNetworkDevice("i-001", device);

        MockVMMProvider mockProvider = (MockVMMProvider) provider;
        assertTrue(mockProvider.getAttachedNetworkDeviceIds("i-001").contains("eni-1"));
    }

    @Test
    void detachNetworkDevice_marksDeviceAsNotAttached() {
        provider.createVM("i-001", 2, 4096L, "ami-abc");
        VirtualNetworkDevice device = factory.createNetworkDevice("eni-1", "02:00:00:00:00:01");
        provider.attachNetworkDevice("i-001", device);

        provider.detachNetworkDevice("i-001", "eni-1");

        assertFalse(device.isAttached());
        MockVMMProvider mockProvider = (MockVMMProvider) provider;
        assertFalse(mockProvider.getAttachedNetworkDeviceIds("i-001").contains("eni-1"));
    }

    // ── Configurable failures: transient ─────────────────────────────────────

    @Test
    void transientFailure_startVM_throwsVMMExceptionWithIsTransientTrue() {
        MockVMMConfig config = new MockVMMConfig().failOn("startVM", true);
        VMMProvider failingProvider = new MockVMMProviderFactory(config).createProvider();
        failingProvider.createVM("i-001", 2, 4096L, "ami-abc");

        VMMException ex = assertThrows(VMMException.class, () -> failingProvider.startVM("i-001"));
        assertTrue(ex.isTransient(), "startVM failure should be transient (retryable)");
    }

    @Test
    void transientFailure_createVM_throwsVMMExceptionWithIsTransientTrue() {
        MockVMMConfig config = new MockVMMConfig().failOn("createVM", true);
        VMMProvider failingProvider = new MockVMMProviderFactory(config).createProvider();

        VMMException ex = assertThrows(VMMException.class,
                () -> failingProvider.createVM("i-001", 2, 4096L, "ami-abc"));
        assertTrue(ex.isTransient());
    }

    // ── Configurable failures: terminal ──────────────────────────────────────

    @Test
    void terminalFailure_startVM_throwsVMMExceptionWithIsTransientFalse() {
        MockVMMConfig config = new MockVMMConfig().failOn("startVM", false);
        VMMProvider failingProvider = new MockVMMProviderFactory(config).createProvider();
        failingProvider.createVM("i-001", 2, 4096L, "ami-abc");

        VMMException ex = assertThrows(VMMException.class, () -> failingProvider.startVM("i-001"));
        assertFalse(ex.isTransient(), "startVM failure should be terminal (not retryable)");
    }

    @Test
    void terminalFailure_terminateVM_throwsVMMExceptionWithIsTransientFalse() {
        MockVMMConfig config = new MockVMMConfig().failOn("terminateVM", false);
        VMMProvider failingProvider = new MockVMMProviderFactory(config).createProvider();
        failingProvider.createVM("i-001", 2, 4096L, "ami-abc");

        VMMException ex = assertThrows(VMMException.class, () -> failingProvider.terminateVM("i-001"));
        assertFalse(ex.isTransient());
    }

    // ── clearFailure restores normal operation ────────────────────────────────

    @Test
    void clearFailure_allowsOperationToSucceedAfterFailureWasConfigured() {
        MockVMMConfig config = new MockVMMConfig().failOn("startVM", true);
        VMMProvider failingProvider = new MockVMMProviderFactory(config).createProvider();
        failingProvider.createVM("i-001", 2, 4096L, "ami-abc");

        // Confirm it fails first
        assertThrows(VMMException.class, () -> failingProvider.startVM("i-001"));

        // Clear the failure and retry
        config.clearFailure("startVM");
        assertDoesNotThrow(() -> failingProvider.startVM("i-001"));
        assertEquals(VMStatus.RUNNING, failingProvider.getVMStatus("i-001"));
    }

    // ── Operations on unknown VM throw terminal VMMException ──────────────────

    @Test
    void startVM_unknownInstance_throwsTerminalVMMException() {
        VMMException ex = assertThrows(VMMException.class, () -> provider.startVM("i-unknown"));
        assertFalse(ex.isTransient(), "Unknown VM error should be terminal");
    }

    @Test
    void terminateVM_unknownInstance_throwsTerminalVMMException() {
        VMMException ex = assertThrows(VMMException.class, () -> provider.terminateVM("i-unknown"));
        assertFalse(ex.isTransient());
    }

    // ── Multiple VMs are independent ─────────────────────────────────────────

    @Test
    void multipleVMs_lifecyclesAreIndependent() {
        provider.createVM("i-001", 2, 4096L, "ami-a");
        provider.createVM("i-002", 4, 8192L, "ami-b");

        provider.startVM("i-001");
        // i-002 should still be STOPPED
        assertEquals(VMStatus.RUNNING, provider.getVMStatus("i-001"));
        assertEquals(VMStatus.STOPPED, provider.getVMStatus("i-002"));

        provider.terminateVM("i-001");
        // i-002 should be unaffected
        assertEquals(VMStatus.STOPPED, provider.getVMStatus("i-002"));
    }
}
