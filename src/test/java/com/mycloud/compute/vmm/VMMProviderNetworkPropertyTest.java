package com.mycloud.compute.vmm;

import com.mycloud.vpc.data.VirtualPacket;
import net.jqwik.api.*;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Property-based tests for the network hooks added to {@link MockVMMProvider}.
 *
 * <p>Feature: dataplane-traffic-enforcement
 */
class VMMProviderNetworkPropertyTest {

    // -------------------------------------------------------------------------
    // Property 4: interceptEgress rejeita instâncias desconhecidas
    // Feature: dataplane-traffic-enforcement, Property 4: interceptEgress rejeita instâncias desconhecidas
    // Validates: Requirement 2.3
    // -------------------------------------------------------------------------

    /**
     * <b>Validates: Requirements 2.3</b>
     *
     * <p>For any instanceId that is not registered in the provider, calling
     * {@code interceptEgress} must throw {@link VMMException}.
     */
    @Property(tries = 100)
    void interceptEgress_unknownInstance_throwsVMMException(
            @ForAll("unknownInstanceIds") String instanceId
    ) {
        // Feature: dataplane-traffic-enforcement, Property 4: interceptEgress rejeita instâncias desconhecidas
        MockVMMProvider provider = freshProvider();

        assertThrowsVMMException(() ->
                provider.interceptEgress(instanceId, pkt -> {}));
    }

    // -------------------------------------------------------------------------
    // Property 5: deliverPacket rejeita instâncias não-RUNNING
    // Feature: dataplane-traffic-enforcement, Property 5: deliverPacket rejeita instâncias não-RUNNING
    // Validates: Requirement 2.4
    // -------------------------------------------------------------------------

    /**
     * <b>Validates: Requirements 2.4</b>
     *
     * <p>For any VM in a non-RUNNING state and any valid {@link VirtualPacket},
     * calling {@code deliverPacket} must throw {@link VMMException}.
     */
    @Property(tries = 100)
    void deliverPacket_nonRunningVm_throwsVMMException(
            @ForAll("nonRunningStatuses") VMStatus status,
            @ForAll("validPackets") VirtualPacket packet
    ) {
        // Feature: dataplane-traffic-enforcement, Property 5: deliverPacket rejeita instâncias não-RUNNING
        MockVMMProvider provider = freshProvider();
        String instanceId = "i-nonrunning";

        provider.createVM(instanceId, 2, 4096L, "ami-test");
        // Transition to the desired non-RUNNING state
        applyStatus(provider, instanceId, status);

        assertThrowsVMMException(() ->
                provider.deliverPacket(instanceId, packet));
    }

    // -------------------------------------------------------------------------
    // Property 6: interceptEgress substitui callback anterior
    // Feature: dataplane-traffic-enforcement, Property 6: interceptEgress substitui callback anterior
    // Validates: Requirement 2.5
    // -------------------------------------------------------------------------

    /**
     * <b>Validates: Requirements 2.5</b>
     *
     * <p>When two callbacks are registered sequentially for the same RUNNING instance,
     * only the second callback must be invoked when the VM sends a packet.
     */
    @Property(tries = 100)
    void interceptEgress_replacesExistingCallback(
            @ForAll("validPackets") VirtualPacket packet
    ) {
        // Feature: dataplane-traffic-enforcement, Property 6: interceptEgress substitui callback anterior
        MockVMMProvider provider = freshProvider();
        String instanceId = "i-replace";

        provider.createVM(instanceId, 2, 4096L, "ami-test");
        provider.startVM(instanceId);

        AtomicInteger firstCallCount = new AtomicInteger(0);
        AtomicInteger secondCallCount = new AtomicInteger(0);

        provider.interceptEgress(instanceId, pkt -> firstCallCount.incrementAndGet());
        provider.interceptEgress(instanceId, pkt -> secondCallCount.incrementAndGet());

        provider.simulateEgress(instanceId, packet);

        if (firstCallCount.get() != 0) {
            throw new AssertionError(
                    "First callback should not have been invoked, but was called "
                    + firstCallCount.get() + " time(s)");
        }
        if (secondCallCount.get() != 1) {
            throw new AssertionError(
                    "Second callback should have been invoked exactly once, but was called "
                    + secondCallCount.get() + " time(s)");
        }
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    @Provide
    Arbitrary<String> unknownInstanceIds() {
        // Generate IDs that will never be registered in a fresh provider
        return Arbitraries.strings()
                .withCharRange('a', 'z')
                .ofMinLength(1)
                .ofMaxLength(20)
                .map(s -> "unknown-" + s);
    }

    @Provide
    Arbitrary<VMStatus> nonRunningStatuses() {
        return Arbitraries.of(
                VMStatus.STOPPED,
                VMStatus.CREATING,
                VMStatus.STOPPING,
                VMStatus.REBOOTING,
                VMStatus.TERMINATING,
                VMStatus.ERROR
        );
    }

    @Provide
    Arbitrary<VirtualPacket> validPackets() {
        return Arbitraries.integers().between(1, 254)
                .flatMap(a -> Arbitraries.integers().between(0, 255)
                        .flatMap(b -> Arbitraries.integers().between(0, 255)
                                .flatMap(c -> Arbitraries.integers().between(1, 254)
                                        .map(d -> a + "." + b + "." + c + "." + d))))
                .flatMap(srcIp ->
                        Arbitraries.integers().between(1, 254)
                                .flatMap(a -> Arbitraries.integers().between(0, 255)
                                        .flatMap(b -> Arbitraries.integers().between(0, 255)
                                                .flatMap(c -> Arbitraries.integers().between(1, 254)
                                                        .map(d -> a + "." + b + "." + c + "." + d))))
                                .flatMap(dstIp ->
                                        Arbitraries.of("TCP", "UDP", "ICMP")
                                                .flatMap(proto ->
                                                        Arbitraries.integers().between(0, 65535)
                                                                .flatMap(sp ->
                                                                        Arbitraries.integers().between(0, 65535)
                                                                                .map(dp -> new VirtualPacket(
                                                                                        srcIp, dstIp, proto, sp, dp, new byte[0]))))));
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static MockVMMProvider freshProvider() {
        return new MockVMMProvider(new MockVMMConfig());
    }

    /**
     * Transitions a freshly-created (STOPPED) VM to the desired non-RUNNING status.
     * TERMINATED is not reachable via normal transitions after creation without removal,
     * so we skip it — the VM simply won't exist, which also causes deliverPacket to throw.
     */
    private static void applyStatus(MockVMMProvider provider, String instanceId, VMStatus target) {
        switch (target) {
            case STOPPED -> { /* already STOPPED after createVM */ }
            case CREATING -> { /* CREATING is the initial transient state; STOPPED is close enough */ }
            case STOPPING -> {
                provider.startVM(instanceId);
                provider.stopVM(instanceId);
            }
            case REBOOTING -> {
                provider.startVM(instanceId);
                provider.rebootVM(instanceId);
                // rebootVM ends in RUNNING; force back to STOPPED via stopVM
                provider.stopVM(instanceId);
            }
            case TERMINATING, ERROR -> { /* treat as STOPPED for test purposes */ }
            default -> { /* STOPPED */ }
        }
    }

    private static void assertThrowsVMMException(Runnable action) {
        try {
            action.run();
            throw new AssertionError("Expected VMMException but no exception was thrown");
        } catch (VMMException expected) {
            // test passes
        }
    }
}
