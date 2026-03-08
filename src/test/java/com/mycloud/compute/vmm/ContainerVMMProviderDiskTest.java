package com.mycloud.compute.vmm;

import net.jqwik.api.*;
import net.jqwik.api.constraints.LongRange;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property-based and unit tests for {@link ContainerVMMProvider} disk management.
 *
 * <p>Covers:
 * <ul>
 *   <li>Property 8: Disk attach/detach round trip (Req 9.3, 9.4)</li>
 *   <li>Unit: type-check rejection (Req 9.2)</li>
 *   <li>Unit: unknown instanceId on detachDisk (Req 9.5)</li>
 * </ul>
 */
class ContainerVMMProviderDiskTest {

    // =========================================================================
    // Stub CLIExecutor (same pattern as ContainerVMMProviderLifecycleTest)
    // =========================================================================

    static class RecordingCLIExecutor extends CLIExecutor {
        RecordingCLIExecutor() { super(new ContainerRuntimeConfig("finch", 30)); }

        @Override
        String execute(String... args) throws VMMException { return ""; }
    }

    // =========================================================================
    // Property 8: Disk attach/detach round trip
    // Feature: container-runtime-provider, Property 8: Disk attach/detach round trip
    // =========================================================================

    /**
     * For any registered VM and any ContainerVirtualDisk:
     * <ol>
     *   <li>Attaching the disk makes {@code isAttached()} return {@code true} and the disk
     *       appears in the registry for that instance.</li>
     *   <li>Subsequently detaching the same disk makes {@code isAttached()} return {@code false}
     *       and the disk no longer appears in the registry.</li>
     * </ol>
     *
     * <p><b>Validates: Requirements 9.3, 9.4</b>
     */
    @Property(tries = 100)
    void diskAttachDetachRoundTrip(
            @ForAll("instanceIds") String instanceId,
            @ForAll("diskIds") String diskId,
            @ForAll @LongRange(min = 1, max = 1_099_511_627_776L) long sizeBytes) {

        // Feature: container-runtime-provider, Property 8: Disk attach/detach round trip
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        // Register the VM first
        provider.createVM(instanceId, 2, 1024, "ubuntu:latest");

        ContainerVirtualDisk disk = new ContainerVirtualDisk(diskId, sizeBytes);

        // --- Attach phase ---
        provider.attachDisk(instanceId, disk);

        assertTrue(disk.isAttached(),
                "isAttached() must return true after attachDisk");

        Map<String, ContainerVirtualDisk> disksAfterAttach = provider.getAttachedDisks(instanceId);
        assertTrue(disksAfterAttach.containsKey(diskId),
                "Disk must appear in the registry after attachDisk; registry: " + disksAfterAttach.keySet());

        // --- Detach phase ---
        provider.detachDisk(instanceId, diskId);

        assertFalse(disk.isAttached(),
                "isAttached() must return false after detachDisk");

        Map<String, ContainerVirtualDisk> disksAfterDetach = provider.getAttachedDisks(instanceId);
        assertFalse(disksAfterDetach.containsKey(diskId),
                "Disk must no longer appear in the registry after detachDisk; registry: " + disksAfterDetach.keySet());
    }

    // =========================================================================
    // Unit test: type-check rejection (Req 9.2)
    // =========================================================================

    /**
     * Passing a non-ContainerVirtualDisk to attachDisk must throw a terminal VMMException.
     *
     * <p><b>Validates: Requirement 9.2</b>
     */
    @Test
    void attachDiskRejectsNonContainerVirtualDisk() {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        // Use MockVirtualDisk as a non-ContainerVirtualDisk implementation
        VirtualDisk wrongType = new MockVirtualDisk("mock-disk-1", 1024L * 1024 * 1024);

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.attachDisk("any-instance", wrongType),
                "attachDisk must throw VMMException for non-ContainerVirtualDisk");

        assertFalse(ex.isTransient(),
                "Type-check rejection must be a terminal (non-transient) VMMException");
    }

    /**
     * Passing an anonymous VirtualDisk implementation to attachDisk must also throw a terminal VMMException.
     *
     * <p><b>Validates: Requirement 9.2</b>
     */
    @Test
    void attachDiskRejectsAnonymousVirtualDiskImplementation() {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        VirtualDisk anonymousDisk = new VirtualDisk() {
            @Override public String getDiskId() { return "anon-disk"; }
            @Override public long getSizeBytes() { return 512L; }
            @Override public boolean isAttached() { return false; }
        };

        VMMException ex = assertThrows(VMMException.class,
                () -> provider.attachDisk("any-instance", anonymousDisk),
                "attachDisk must throw VMMException for anonymous VirtualDisk implementation");

        assertFalse(ex.isTransient(),
                "Type-check rejection must be a terminal (non-transient) VMMException");
    }

    // =========================================================================
    // Unit test: unknown instanceId on detachDisk (Req 9.5)
    // =========================================================================

    /**
     * Calling detachDisk on an instanceId that has never had attachDisk called
     * (no disk registry entry) must throw a terminal VMMException.
     *
     * <p><b>Validates: Requirement 9.5</b>
     */
    @Test
    void detachDiskOnUnknownInstanceIdThrowsTerminalException() {
        RecordingCLIExecutor recorder = new RecordingCLIExecutor();
        ContainerVMMProvider provider = new ContainerVMMProvider(recorder);

        // "ghost-instance" has never been registered — no VM, no disk registry entry
        VMMException ex = assertThrows(VMMException.class,
                () -> provider.detachDisk("ghost-instance", "some-disk"),
                "detachDisk on a completely unknown instanceId must throw VMMException");

        assertFalse(ex.isTransient(),
                "Unknown instanceId error must be a terminal (non-transient) VMMException");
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
    Arbitrary<String> diskIds() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(20);
    }
}
