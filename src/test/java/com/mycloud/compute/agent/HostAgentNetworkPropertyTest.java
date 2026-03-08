package com.mycloud.compute.agent;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.vmm.MockVMMConfig;
import com.mycloud.compute.vmm.MockVMMProvider;
import com.mycloud.compute.vmm.VMStatus;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.VirtualPacket;
import com.mycloud.vpc.repository.InMemoryAttachmentRepository;
import com.mycloud.vpc.repository.InMemoryVirtualNetworkRepository;
import net.jqwik.api.*;

import java.util.List;
import java.util.Map;

/**
 * Property-based tests for {@link HostAgent} network integration.
 *
 * <p>Feature: dataplane-traffic-enforcement
 */
class HostAgentNetworkPropertyTest {

    // =========================================================================
    // Property 10: HostAgent registra/desregistra callback no ciclo de vida
    // Feature: dataplane-traffic-enforcement, Property 10: HostAgent registra/desregistra callback no ciclo de vida
    // Validates: Requirements 4.1, 4.2
    // =========================================================================

    /**
     * <b>Validates: Requirements 4.1, 4.2</b>
     *
     * <p>When an instance transitions to RUNNING, the HostAgent must register an egress
     * callback via interceptEgress. When the instance is terminated or stopped, the
     * callback must be removed.
     */
    @Property(tries = 100)
    void hostAgent_registersCallbackOnRunning_andRemovesOnTerminatedOrStopped(
            @ForAll("instanceIds") String instanceId,
            @ForAll("terminalStatuses") VMStatus terminalStatus
    ) {
        // Feature: dataplane-traffic-enforcement, Property 10: HostAgent registra/desregistra callback no ciclo de vida
        MockVMMProvider vmmProvider = new MockVMMProvider(new MockVMMConfig());
        TrackingRuntimeAdapter runtimeAdapter = new TrackingRuntimeAdapter(vmmProvider);
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        FlowLogger flowLogger = new FlowLogger();

        HostAgent agent = new HostAgent(
                "host-test",
                vmmProvider,
                runtimeAdapter,
                serviceRegistry,
                flowLogger,
                new InMemoryVirtualNetworkRepository(),
                new InMemoryAttachmentRepository());

        // Create and start the VM so it is RUNNING
        vmmProvider.createVM(instanceId, 2, 1024L, "ami-test");
        vmmProvider.startVM(instanceId);

        // Reconcile with RUNNING desired state — should register callback
        DesiredInstanceSpec runningSpec = new DesiredInstanceSpec(
                instanceId, 1L, 2, 1024L, "ami-test",
                List.of(), List.of(), null, InstanceState.RUNNING, Map.of());
        agent.reconcile(runningSpec, null);

        // Verify callback was registered by simulating egress
        VirtualPacket testPacket = new VirtualPacket("10.0.0.1", "10.0.0.2", "TCP", 1234, 80, new byte[0]);
        vmmProvider.simulateEgress(instanceId, testPacket);

        if (!runtimeAdapter.wasForwardPacketCalled()) {
            throw new AssertionError(
                    "Egress callback should have been registered and invoked after RUNNING transition");
        }

        // Transition to terminal state
        runtimeAdapter.resetForwardPacketCalled();
        if (terminalStatus == VMStatus.TERMINATED) {
            vmmProvider.terminateVM(instanceId);
        } else {
            vmmProvider.stopVM(instanceId);
        }

        // Reconcile again — should remove callback
        InstanceState terminalInstanceState = terminalStatus == VMStatus.TERMINATED
                ? InstanceState.TERMINATED : InstanceState.STOPPED;
        DesiredInstanceSpec terminalSpec = new DesiredInstanceSpec(
                instanceId, 2L, 2, 1024L, "ami-test",
                List.of(), List.of(), null, terminalInstanceState, Map.of());
        agent.reconcile(terminalSpec, null);

        // For STOPPED: verify callback was removed by simulating egress again
        if (terminalStatus == VMStatus.STOPPED) {
            runtimeAdapter.resetForwardPacketCalled();
            vmmProvider.simulateEgress(instanceId, testPacket);
            if (runtimeAdapter.wasForwardPacketCalled()) {
                throw new AssertionError(
                        "Egress callback should have been removed after STOPPED transition");
            }
        }
        // For TERMINATED: VM is removed from MockVMMProvider, so we just verify no exception was thrown
    }

    // =========================================================================
    // Property 11: HostAgent captura exceções do forwardPacket
    // Feature: dataplane-traffic-enforcement, Property 11: HostAgent captura exceções do forwardPacket
    // Validates: Requirements 4.4, 8.2
    // =========================================================================

    /**
     * <b>Validates: Requirements 4.4, 8.2</b>
     *
     * <p>For any exception thrown by RuntimeAdapter.forwardPacket(), HostAgent.onEgressPacket()
     * must catch the exception and not propagate it to the caller.
     */
    @Property(tries = 100)
    void hostAgent_onEgressPacket_catchesAllExceptions(
            @ForAll("validPackets") VirtualPacket packet,
            @ForAll("instanceIds") String instanceId,
            @ForAll("exceptionMessages") String exceptionMessage
    ) {
        // Feature: dataplane-traffic-enforcement, Property 11: HostAgent captura exceções do forwardPacket
        MockVMMProvider vmmProvider = new MockVMMProvider(new MockVMMConfig());
        ThrowingRuntimeAdapter throwingAdapter = new ThrowingRuntimeAdapter(
                vmmProvider, new RuntimeException(exceptionMessage));
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);

        HostAgent agent = new HostAgent(
                "host-test",
                vmmProvider,
                throwingAdapter,
                serviceRegistry,
                new FlowLogger(),
                new InMemoryVirtualNetworkRepository(),
                new InMemoryAttachmentRepository());

        // onEgressPacket must not throw, regardless of what forwardPacket throws
        try {
            agent.onEgressPacket(instanceId, packet);
        } catch (Exception e) {
            throw new AssertionError(
                    "onEgressPacket must not propagate exceptions from forwardPacket, but threw: "
                    + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    // =========================================================================
    // Arbitraries / Providers
    // =========================================================================

    @Provide
    Arbitrary<String> instanceIds() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(4).ofMaxLength(12)
                .map(s -> "i-" + s);
    }

    @Provide
    Arbitrary<VMStatus> terminalStatuses() {
        return Arbitraries.of(VMStatus.TERMINATED, VMStatus.STOPPED);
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

    @Provide
    Arbitrary<String> exceptionMessages() {
        return Arbitraries.strings().ofMinLength(1).ofMaxLength(50);
    }

    // =========================================================================
    // Test doubles
    // =========================================================================

    /**
     * RuntimeAdapter that tracks whether forwardPacket was called.
     */
    static class TrackingRuntimeAdapter extends RuntimeAdapter {
        private volatile boolean forwardPacketCalled = false;

        TrackingRuntimeAdapter(com.mycloud.compute.vmm.VMMProvider vmmProvider) {
            super(vmmProvider);
        }

        @Override
        public void forwardPacket(String sourceInstanceId, VirtualPacket packet) {
            forwardPacketCalled = true;
        }

        boolean wasForwardPacketCalled() {
            return forwardPacketCalled;
        }

        void resetForwardPacketCalled() {
            forwardPacketCalled = false;
        }
    }

    /**
     * RuntimeAdapter that always throws the given exception from forwardPacket.
     */
    static class ThrowingRuntimeAdapter extends RuntimeAdapter {
        private final RuntimeException exception;

        ThrowingRuntimeAdapter(com.mycloud.compute.vmm.VMMProvider vmmProvider, RuntimeException exception) {
            super(vmmProvider);
            this.exception = exception;
        }

        @Override
        public void forwardPacket(String sourceInstanceId, VirtualPacket packet) {
            throw exception;
        }
    }
}
