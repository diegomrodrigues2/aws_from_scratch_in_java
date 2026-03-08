package com.mycloud.vpc.data;

import net.jqwik.api.*;

import java.util.Arrays;

/**
 * Property-based tests for {@link VirtualPacket} using jqwik.
 *
 * <p>Feature: dataplane-traffic-enforcement
 */
class VirtualPacketPropertyTest {

    // -------------------------------------------------------------------------
    // Property 1: Round-trip dos campos do VirtualPacket
    // Feature: dataplane-traffic-enforcement, Property 1: Round-trip dos campos do VirtualPacket
    // Validates: Requirement 1.1
    // -------------------------------------------------------------------------

    /**
     * <b>Validates: Requirements 1.1</b>
     *
     * <p>For any valid set of fields, constructing a {@link VirtualPacket} and reading
     * back each field must return exactly the values supplied at construction time.
     */
    @Property(tries = 100)
    void roundTripPreservesAllFields(
            @ForAll("validIps") String sourceIp,
            @ForAll("validIps") String destinationIp,
            @ForAll("protocols") String protocol,
            @ForAll("validPorts") int sourcePort,
            @ForAll("validPorts") int destinationPort,
            @ForAll("payloads") byte[] payload
    ) {
        // Feature: dataplane-traffic-enforcement, Property 1: Round-trip dos campos do VirtualPacket
        VirtualPacket packet = new VirtualPacket(
                sourceIp, destinationIp, protocol, sourcePort, destinationPort, payload);

        assertEqual(sourceIp, packet.sourceIp(), "sourceIp");
        assertEqual(destinationIp, packet.destinationIp(), "destinationIp");
        assertEqual(protocol, packet.protocol(), "protocol");
        assertEqual(sourcePort, packet.sourcePort(), "sourcePort");
        assertEqual(destinationPort, packet.destinationPort(), "destinationPort");
        assertArrayEqual(payload, packet.payload(), "payload");
    }

    // -------------------------------------------------------------------------
    // Property 2: VirtualPacket rejeita entradas inválidas
    // Feature: dataplane-traffic-enforcement, Property 2: VirtualPacket rejeita entradas inválidas
    // Validates: Requirements 1.2, 1.3, 1.4
    // -------------------------------------------------------------------------

    /**
     * <b>Validates: Requirements 1.2, 1.3, 1.4</b>
     *
     * <p>Constructing a {@link VirtualPacket} with a null or blank {@code sourceIp}
     * must always throw {@link IllegalArgumentException}.
     */
    @Property(tries = 100)
    void rejectsNullOrBlankSourceIp(@ForAll("nullOrBlanks") String badIp) {
        // Feature: dataplane-traffic-enforcement, Property 2: VirtualPacket rejeita entradas inválidas
        assertThrowsIllegalArgument(() ->
                new VirtualPacket(badIp, "10.0.0.2", "TCP", 1024, 80, new byte[0]));
    }

    /**
     * <b>Validates: Requirements 1.2, 1.3, 1.4</b>
     *
     * <p>Constructing a {@link VirtualPacket} with a null or blank {@code destinationIp}
     * must always throw {@link IllegalArgumentException}.
     */
    @Property(tries = 100)
    void rejectsNullOrBlankDestinationIp(@ForAll("nullOrBlanks") String badIp) {
        // Feature: dataplane-traffic-enforcement, Property 2: VirtualPacket rejeita entradas inválidas
        assertThrowsIllegalArgument(() ->
                new VirtualPacket("10.0.0.1", badIp, "TCP", 1024, 80, new byte[0]));
    }

    /**
     * <b>Validates: Requirements 1.2, 1.3, 1.4</b>
     *
     * <p>Constructing a {@link VirtualPacket} with a null or blank {@code protocol}
     * must always throw {@link IllegalArgumentException}.
     */
    @Property(tries = 100)
    void rejectsNullOrBlankProtocol(@ForAll("nullOrBlanks") String badProtocol) {
        // Feature: dataplane-traffic-enforcement, Property 2: VirtualPacket rejeita entradas inválidas
        assertThrowsIllegalArgument(() ->
                new VirtualPacket("10.0.0.1", "10.0.0.2", badProtocol, 1024, 80, new byte[0]));
    }

    /**
     * <b>Validates: Requirements 1.2, 1.3, 1.4</b>
     *
     * <p>Constructing a {@link VirtualPacket} with a {@code sourcePort} outside 0–65535
     * must always throw {@link IllegalArgumentException}.
     */
    @Property(tries = 100)
    void rejectsOutOfRangeSourcePort(@ForAll("outOfRangePorts") int badPort) {
        // Feature: dataplane-traffic-enforcement, Property 2: VirtualPacket rejeita entradas inválidas
        assertThrowsIllegalArgument(() ->
                new VirtualPacket("10.0.0.1", "10.0.0.2", "TCP", badPort, 80, new byte[0]));
    }

    /**
     * <b>Validates: Requirements 1.2, 1.3, 1.4</b>
     *
     * <p>Constructing a {@link VirtualPacket} with a {@code destinationPort} outside 0–65535
     * must always throw {@link IllegalArgumentException}.
     */
    @Property(tries = 100)
    void rejectsOutOfRangeDestinationPort(@ForAll("outOfRangePorts") int badPort) {
        // Feature: dataplane-traffic-enforcement, Property 2: VirtualPacket rejeita entradas inválidas
        assertThrowsIllegalArgument(() ->
                new VirtualPacket("10.0.0.1", "10.0.0.2", "TCP", 1024, badPort, new byte[0]));
    }

    // -------------------------------------------------------------------------
    // Property 3: Cópia defensiva do payload
    // Feature: dataplane-traffic-enforcement, Property 3: Cópia defensiva do payload
    // Validates: Requirement 1.5
    // -------------------------------------------------------------------------

    /**
     * <b>Validates: Requirements 1.5</b>
     *
     * <p>Modifying the array returned by {@code payload()} must not affect subsequent
     * calls to {@code payload()}, and modifying the original array passed to the
     * constructor must not alter the record's stored payload.
     */
    @Property(tries = 100)
    void defensiveCopyPreservesPayloadImmutability(@ForAll("nonEmptyPayloads") byte[] original) {
        // Feature: dataplane-traffic-enforcement, Property 3: Cópia defensiva do payload
        byte[] constructorInput = original.clone();
        VirtualPacket packet = new VirtualPacket(
                "10.0.0.1", "10.0.0.2", "TCP", 1024, 80, constructorInput);

        byte[] firstRead = packet.payload();
        byte[] expectedContent = firstRead.clone();

        // Mutate the array returned by payload() — must not affect subsequent reads
        for (int i = 0; i < firstRead.length; i++) {
            firstRead[i] = (byte) ~firstRead[i];
        }
        assertArrayEqual(expectedContent, packet.payload(),
                "payload() after mutating returned array");

        // Mutate the original constructor input — must not affect the record
        for (int i = 0; i < constructorInput.length; i++) {
            constructorInput[i] = (byte) ~constructorInput[i];
        }
        assertArrayEqual(expectedContent, packet.payload(),
                "payload() after mutating constructor input");
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    @Provide
    Arbitrary<String> validIps() {
        return Arbitraries.integers().between(1, 254)
                .flatMap(a -> Arbitraries.integers().between(0, 255)
                        .flatMap(b -> Arbitraries.integers().between(0, 255)
                                .flatMap(c -> Arbitraries.integers().between(1, 254)
                                        .map(d -> a + "." + b + "." + c + "." + d))));
    }

    @Provide
    Arbitrary<String> protocols() {
        return Arbitraries.of("TCP", "UDP", "ICMP", "tcp", "udp", "icmp");
    }

    @Provide
    Arbitrary<Integer> validPorts() {
        return Arbitraries.integers().between(0, 65535);
    }

    @Provide
    Arbitrary<byte[]> payloads() {
        return Arbitraries.integers().between(0, 64)
                .flatMap(size -> Arbitraries.bytes().array(byte[].class).ofSize(size));
    }

    @Provide
    Arbitrary<byte[]> nonEmptyPayloads() {
        return Arbitraries.integers().between(1, 64)
                .flatMap(size -> Arbitraries.bytes().array(byte[].class).ofSize(size));
    }

    @Provide
    Arbitrary<String> nullOrBlanks() {
        return Arbitraries.of(null, "", "   ", "\t", "\n");
    }

    @Provide
    Arbitrary<Integer> outOfRangePorts() {
        Arbitrary<Integer> negative = Arbitraries.integers().between(Integer.MIN_VALUE, -1);
        Arbitrary<Integer> tooLarge = Arbitraries.integers().between(65536, Integer.MAX_VALUE);
        return Arbitraries.oneOf(negative, tooLarge);
    }

    // =========================================================================
    // Assertion helpers
    // =========================================================================

    private static void assertEqual(Object expected, Object actual, String field) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(
                    "Field '" + field + "': expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void assertArrayEqual(byte[] expected, byte[] actual, String field) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError(
                    "Field '" + field + "': expected " + Arrays.toString(expected)
                    + " but was " + Arrays.toString(actual));
        }
    }

    private static void assertThrowsIllegalArgument(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Expected IllegalArgumentException but no exception was thrown");
        } catch (IllegalArgumentException expected) {
            // test passes
        }
    }
}
