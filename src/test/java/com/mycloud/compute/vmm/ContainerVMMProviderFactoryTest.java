package com.mycloud.compute.vmm;

import net.jqwik.api.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property tests for factory product attribute preservation.
 *
 * <p>Covers:
 * <ul>
 *   <li>Property 7a: ContainerVirtualDisk preserves diskId and sizeBytes (Req 9.1)</li>
 *   <li>Property 7b: ContainerVirtualNetworkDevice preserves deviceId and macAddress (Req 10.1)</li>
 * </ul>
 *
 * <p>Note: {@link ContainerVMMProviderFactory} does not exist yet (task 6.1). These tests
 * exercise the product constructors directly, since the factory simply delegates to them.
 * Unit tests for {@code createProvider()} will be added in task 6.2.
 */
class ContainerVMMProviderFactoryTest {

    // -------------------------------------------------------------------------
    // Property 7a: ContainerVirtualDisk preserves diskId and sizeBytes
    // Feature: container-runtime-provider, Property 7: Factory product attribute preservation
    // -------------------------------------------------------------------------

    /**
     * For any non-null diskId string and positive sizeBytes, constructing a
     * {@link ContainerVirtualDisk} should preserve both attributes exactly.
     *
     * <p><b>Validates: Requirements 9.1</b>
     */
    @Property(tries = 100)
    void diskPreservesDiskIdAndSizeBytes(
            @ForAll("diskIds") String diskId,
            @ForAll("positiveSizeBytes") long sizeBytes) {

        ContainerVirtualDisk disk = new ContainerVirtualDisk(diskId, sizeBytes);

        assertEquals(diskId, disk.getDiskId(),
                "getDiskId() must return the diskId passed to the constructor");
        assertEquals(sizeBytes, disk.getSizeBytes(),
                "getSizeBytes() must return the sizeBytes passed to the constructor");
    }

    // -------------------------------------------------------------------------
    // Property 7b: ContainerVirtualNetworkDevice preserves deviceId and macAddress
    // Feature: container-runtime-provider, Property 7: Factory product attribute preservation
    // -------------------------------------------------------------------------

    /**
     * For any non-null deviceId and macAddress strings, constructing a
     * {@link ContainerVirtualNetworkDevice} should preserve both attributes exactly.
     *
     * <p><b>Validates: Requirements 10.1</b>
     */
    @Property(tries = 100)
    void networkDevicePreservesDeviceIdAndMacAddress(
            @ForAll("deviceIds") String deviceId,
            @ForAll("macAddresses") String macAddress) {

        ContainerVirtualNetworkDevice device =
                new ContainerVirtualNetworkDevice(deviceId, macAddress);

        assertEquals(deviceId, device.getDeviceId(),
                "getDeviceId() must return the deviceId passed to the constructor");
        assertEquals(macAddress, device.getMacAddress(),
                "getMacAddress() must return the macAddress passed to the constructor");
    }

    // -------------------------------------------------------------------------
    // Arbitrary providers
    // -------------------------------------------------------------------------

    /** Non-null, non-empty alphanumeric disk identifiers. */
    @Provide
    Arbitrary<String> diskIds() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(64);
    }

    /** Positive long values representing disk sizes in bytes (1 byte to 1 TiB). */
    @Provide
    Arbitrary<Long> positiveSizeBytes() {
        return Arbitraries.longs().between(1L, 1_099_511_627_776L); // 1 byte to 1 TiB
    }

    /** Non-null, non-empty alphanumeric network device identifiers. */
    @Provide
    Arbitrary<String> deviceIds() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(64);
    }

    /**
     * MAC address strings in the standard colon-separated hex format,
     * e.g. {@code "02:42:ac:11:00:02"}.
     */
    @Provide
    Arbitrary<String> macAddresses() {
        Arbitrary<String> hexByte = Arbitraries.strings()
                .withChars("0123456789abcdef")
                .ofMinLength(2)
                .ofMaxLength(2);
        return Combinators.combine(hexByte, hexByte, hexByte, hexByte, hexByte, hexByte)
                .as((a, b, c, d, e, f) -> a + ":" + b + ":" + c + ":" + d + ":" + e + ":" + f);
    }

    // -------------------------------------------------------------------------
    // Unit tests for factory runtime check (Req 14.1, 14.2)
    // -------------------------------------------------------------------------

    /**
     * When the CLIExecutor throws a VMMException (runtime unavailable), createProvider()
     * must throw a VMMException whose message contains "Container runtime unavailable".
     *
     * <p>Req 14.2
     */
    @Test
    void createProviderThrowsWhenRuntimeUnavailable() {
        CLIExecutor unavailableExecutor = new CLIExecutor(new ContainerRuntimeConfig("/nonexistent/binary", 5));
        ContainerVMMProviderFactory factory = new ContainerVMMProviderFactory(unavailableExecutor);

        VMMException ex = assertThrows(VMMException.class, factory::createProvider);
        assertTrue(ex.getMessage().contains("Container runtime unavailable"),
                "Exception message should contain 'Container runtime unavailable', got: " + ex.getMessage());
    }

    /**
     * When the CLIExecutor succeeds (stub returns empty string for "info"), createProvider()
     * must return a non-null ContainerVMMProvider without throwing.
     *
     * <p>Req 14.1
     */
    @Test
    void createProviderSucceedsWhenRuntimeReachable() {
        // Stub executor: always returns "" (simulates a successful `info` response)
        CLIExecutor stubExecutor = new CLIExecutor(new ContainerRuntimeConfig("sh", 5)) {
            @Override
            String execute(String... args) {
                return "";
            }
        };
        ContainerVMMProviderFactory factory = new ContainerVMMProviderFactory(stubExecutor);

        VMMProvider provider = assertDoesNotThrow(factory::createProvider);
        assertNotNull(provider, "createProvider() must return a non-null VMMProvider");
        assertInstanceOf(ContainerVMMProvider.class, provider,
                "createProvider() must return a ContainerVMMProvider");
    }
}
