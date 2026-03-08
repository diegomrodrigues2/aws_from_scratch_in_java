package com.mycloud.compute.agent;

import com.mycloud.vpc.data.VirtualPacket;
import net.jqwik.api.*;

import java.util.Arrays;
import java.util.List;

/**
 * Property-based tests for VXLAN transport round-trip behaviour.
 *
 * <p>Feature: dataplane-traffic-enforcement
 */
class VxlanTransportPropertyTest {

    // =========================================================================
    // Property 15: Round-trip de encapsulamento/desencapsulamento VXLAN
    // Feature: dataplane-traffic-enforcement, Property 15: Round-trip de encapsulamento/desencapsulamento VXLAN
    // Validates: Requirements 6.1, 6.2
    // =========================================================================

    /**
     * <b>Validates: Requirements 6.1, 6.2</b>
     *
     * <p>For any valid VNI (1–16777215) and any valid {@link VirtualPacket}, sending the
     * packet via {@link InMemoryVxlanTransport} and then reading it back must produce the
     * same VNI and a {@link VirtualPacket} with identical field values — verifying the
     * round-trip property: what goes in comes out unchanged.
     */
    @Property(tries = 200)
    void vxlanTransport_roundTrip_preservesVniAndPacketFields(
            @ForAll("validVnis") int vni,
            @ForAll("validPackets") VirtualPacket packet,
            @ForAll("hostIds") String destinationHostId
    ) {
        // Feature: dataplane-traffic-enforcement, Property 15: Round-trip de encapsulamento/desencapsulamento VXLAN
        InMemoryVxlanTransport transport = new InMemoryVxlanTransport();

        transport.send(destinationHostId, vni, packet);

        List<InMemoryVxlanTransport.SentEntry> entries = transport.getSentEntries();
        if (entries.size() != 1) {
            throw new AssertionError("Expected exactly 1 sent entry, got: " + entries.size());
        }

        InMemoryVxlanTransport.SentEntry entry = entries.get(0);

        // VNI must be preserved
        if (entry.vni() != vni) {
            throw new AssertionError("VNI mismatch: expected " + vni + " but got " + entry.vni());
        }

        // Destination host must be preserved
        if (!destinationHostId.equals(entry.destinationHostId())) {
            throw new AssertionError("destinationHostId mismatch: expected <" + destinationHostId
                    + "> but got <" + entry.destinationHostId() + ">");
        }

        // All VirtualPacket fields must be equivalent to the original
        VirtualPacket stored = entry.packet();
        assertPacketFieldsEqual(packet, stored);
    }

    /**
     * Verifies that multiple packets sent in sequence are all stored and retrievable
     * in order, with their VNIs and fields intact.
     *
     * <b>Validates: Requirements 6.1, 6.2</b>
     */
    @Property(tries = 100)
    void vxlanTransport_multiplePackets_allStoredInOrder(
            @ForAll("validVnis") int vni1,
            @ForAll("validVnis") int vni2,
            @ForAll("validPackets") VirtualPacket packet1,
            @ForAll("validPackets") VirtualPacket packet2,
            @ForAll("hostIds") String host1,
            @ForAll("hostIds") String host2
    ) {
        // Feature: dataplane-traffic-enforcement, Property 15: Round-trip de encapsulamento/desencapsulamento VXLAN
        InMemoryVxlanTransport transport = new InMemoryVxlanTransport();

        transport.send(host1, vni1, packet1);
        transport.send(host2, vni2, packet2);

        List<InMemoryVxlanTransport.SentEntry> entries = transport.getSentEntries();
        if (entries.size() != 2) {
            throw new AssertionError("Expected 2 entries, got: " + entries.size());
        }

        // First entry
        if (entries.get(0).vni() != vni1) {
            throw new AssertionError("First entry VNI mismatch");
        }
        assertPacketFieldsEqual(packet1, entries.get(0).packet());

        // Second entry
        if (entries.get(1).vni() != vni2) {
            throw new AssertionError("Second entry VNI mismatch");
        }
        assertPacketFieldsEqual(packet2, entries.get(1).packet());
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    @Provide
    Arbitrary<Integer> validVnis() {
        return Arbitraries.integers().between(1, 16_777_215);
    }

    @Provide
    Arbitrary<String> hostIds() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(3).ofMaxLength(10)
                .map(s -> "host-" + s);
    }

    @Provide
    Arbitrary<VirtualPacket> validPackets() {
        Arbitrary<String> ipArb = Arbitraries.integers().between(1, 254)
                .flatMap(a -> Arbitraries.integers().between(0, 255)
                        .flatMap(b -> Arbitraries.integers().between(0, 255)
                                .flatMap(c -> Arbitraries.integers().between(1, 254)
                                        .map(d -> a + "." + b + "." + c + "." + d))));

        return ipArb.flatMap(srcIp ->
                ipArb.flatMap(dstIp ->
                        Arbitraries.of("TCP", "UDP", "ICMP").flatMap(proto ->
                                Arbitraries.integers().between(0, 65535).flatMap(sp ->
                                        Arbitraries.integers().between(0, 65535).flatMap(dp ->
                                                Arbitraries.bytes().array(byte[].class).ofMaxSize(32)
                                                        .map(payload -> new VirtualPacket(
                                                                srcIp, dstIp, proto, sp, dp, payload)))))));
    }

    // =========================================================================
    // Assertion helpers
    // =========================================================================

    private static void assertPacketFieldsEqual(VirtualPacket expected, VirtualPacket actual) {
        assertFieldEquals(expected.sourceIp(), actual.sourceIp(), "sourceIp");
        assertFieldEquals(expected.destinationIp(), actual.destinationIp(), "destinationIp");
        assertFieldEquals(expected.protocol(), actual.protocol(), "protocol");
        assertIntEquals(expected.sourcePort(), actual.sourcePort(), "sourcePort");
        assertIntEquals(expected.destinationPort(), actual.destinationPort(), "destinationPort");
        if (!Arrays.equals(expected.payload(), actual.payload())) {
            throw new AssertionError("payload mismatch: arrays differ");
        }
    }

    private static void assertFieldEquals(Object expected, Object actual, String field) {
        if (!java.util.Objects.equals(expected, actual)) {
            throw new AssertionError(
                    "Field '" + field + "': expected <" + expected + "> but was <" + actual + ">");
        }
    }

    private static void assertIntEquals(int expected, int actual, String field) {
        if (expected != actual) {
            throw new AssertionError(
                    "Field '" + field + "': expected <" + expected + "> but was <" + actual + ">");
        }
    }
}
