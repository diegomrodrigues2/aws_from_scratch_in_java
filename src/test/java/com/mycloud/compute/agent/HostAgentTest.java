package com.mycloud.compute.agent;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.vmm.MockVMMConfig;
import com.mycloud.compute.vmm.MockVMMProviderFactory;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for HostAgent and ReconciliationLoop.
 * Requirements: 7.2, 7.3, 7.4, 7.5, 7.6
 */
class HostAgentTest {

    private ServiceRegistry serviceRegistry;
    private HostAgent agent;

    private static final String HOST_ID = "host-1";
    private static final String INSTANCE_ID = "i-abc123";

    @BeforeEach
    void setUp() {
        serviceRegistry = new ServiceRegistry(new InMemoryServiceInstanceRepository(), 30_000L);
        agent = new HostAgent(HOST_ID, new MockVMMProviderFactory(), serviceRegistry);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private DesiredInstanceSpec spec(long version, InstanceState desiredState) {
        return new DesiredInstanceSpec(
            INSTANCE_ID, version, 2, 1024L, "ami-test",
            List.of(), List.of(), null, desiredState, Map.of()
        );
    }

    private ObservedInstanceState observed(long appliedVersion, InstanceState phase) {
        return new ObservedInstanceState(
            INSTANCE_ID, phase, "HEALTHY", appliedVersion, Map.of(), null, false, System.currentTimeMillis()
        );
    }

    // ── Idempotency ───────────────────────────────────────────────────────────

    /**
     * Requirement 7.4: HostAgent skips reconciliation when spec version equals applied version.
     */
    @Test
    void reconcile_sameVersion_isSkipped() {
        ObservedInstanceState current = observed(5L, InstanceState.RUNNING);
        DesiredInstanceSpec desired = spec(5L, InstanceState.RUNNING);

        List<ObservedInstanceState> reported = new ArrayList<>();
        agent.setStateReporter(reported::add);

        agent.reconcile(desired, current);

        assertTrue(reported.isEmpty(), "Should skip reconciliation when version is already applied");
    }

    /**
     * Requirement 7.4: HostAgent skips reconciliation when desired version is lower than applied.
     */
    @Test
    void reconcile_lowerVersion_isSkipped() {
        ObservedInstanceState current = observed(10L, InstanceState.RUNNING);
        DesiredInstanceSpec desired = spec(9L, InstanceState.RUNNING);

        List<ObservedInstanceState> reported = new ArrayList<>();
        agent.setStateReporter(reported::add);

        agent.reconcile(desired, current);

        assertTrue(reported.isEmpty(), "Should skip reconciliation when desired version is lower than applied");
    }

    // ── Convergence ───────────────────────────────────────────────────────────

    /**
     * Requirement 7.3: Higher version triggers convergence and state is reported.
     */
    @Test
    void reconcile_higherVersion_triggersConvergence() {
        ObservedInstanceState current = observed(1L, InstanceState.PENDING);
        DesiredInstanceSpec desired = spec(2L, InstanceState.RUNNING);

        List<ObservedInstanceState> reported = new ArrayList<>();
        agent.setStateReporter(reported::add);

        agent.reconcile(desired, current);

        assertFalse(reported.isEmpty(), "Should report state after convergence");
        ObservedInstanceState result = reported.get(0);
        assertEquals(INSTANCE_ID, result.instanceId());
        assertEquals(2L, result.appliedVersion());
        assertEquals(InstanceState.RUNNING, result.currentPhase());
    }

    /**
     * Requirement 7.2: First reconciliation (null current) triggers VM creation and start.
     */
    @Test
    void reconcile_nullCurrent_triggersConvergence() {
        DesiredInstanceSpec desired = spec(1L, InstanceState.RUNNING);

        List<ObservedInstanceState> reported = new ArrayList<>();
        agent.setStateReporter(reported::add);

        agent.reconcile(desired, null);

        assertFalse(reported.isEmpty(), "Should report state on first reconciliation");
        assertEquals(InstanceState.RUNNING, reported.get(0).currentPhase());
    }

    // ── ObservedInstanceState publication ─────────────────────────────────────

    /**
     * Requirement 7.5: ObservedInstanceState is stored internally after reconciliation.
     */
    @Test
    void reconcile_publishesObservedState_afterConvergence() {
        DesiredInstanceSpec desired = spec(1L, InstanceState.RUNNING);

        agent.reconcile(desired, null);

        ObservedInstanceState state = agent.getObservedState(INSTANCE_ID);
        assertNotNull(state, "ObservedInstanceState should be stored after reconciliation");
        assertEquals(INSTANCE_ID, state.instanceId());
        assertEquals(1L, state.appliedVersion());
        assertEquals(InstanceState.RUNNING, state.currentPhase());
        assertNull(state.error());
    }

    /**
     * Requirement 7.5: stateReporter callback receives ObservedInstanceState after reconciliation.
     */
    @Test
    void reconcile_stateReporter_receivesObservedState() {
        DesiredInstanceSpec desired = spec(1L, InstanceState.RUNNING);
        List<ObservedInstanceState> received = new ArrayList<>();
        agent.setStateReporter(received::add);

        agent.reconcile(desired, null);

        assertEquals(1, received.size());
        assertEquals(InstanceState.RUNNING, received.get(0).currentPhase());
    }

    /**
     * Requirement 7.5: Multiple instances are tracked independently.
     */
    @Test
    void reconcile_multipleInstances_trackedIndependently() {
        String instanceA = "i-aaa";
        String instanceB = "i-bbb";

        DesiredInstanceSpec specA = new DesiredInstanceSpec(
            instanceA, 1L, 2, 1024L, "ami-test", List.of(), List.of(), null, InstanceState.RUNNING, Map.of());
        DesiredInstanceSpec specB = new DesiredInstanceSpec(
            instanceB, 1L, 4, 2048L, "ami-test", List.of(), List.of(), null, InstanceState.RUNNING, Map.of());

        agent.reconcile(specA, null);
        agent.reconcile(specB, null);

        assertEquals(InstanceState.RUNNING, agent.getObservedState(instanceA).currentPhase());
        assertEquals(InstanceState.RUNNING, agent.getObservedState(instanceB).currentPhase());
        assertEquals(2, agent.getAllObservedStates().size());
    }

    // ── Heartbeat ─────────────────────────────────────────────────────────────

    /**
     * Requirement 7.6: start() registers the agent in the ServiceRegistry as HEALTHY.
     */
    @Test
    void start_registersAgentInServiceRegistry() {
        agent.start("10.0.0.1", 9090, Map.of("az", "us-east-1b", "vcpus_total", "32"));

        List<ServiceInstance> instances = serviceRegistry.getHealthyInstances(HostAgent.SERVICE_ID);
        assertEquals(1, instances.size());
        ServiceInstance registered = instances.get(0);
        assertEquals(HOST_ID, registered.instanceId());
        assertEquals("10.0.0.1", registered.host());
        assertEquals(9090, registered.port());

        agent.stop();
    }

    /**
     * Requirement 7.6: HeartbeatPublisher.sendHeartbeat() keeps the agent alive in ServiceRegistry.
     */
    @Test
    void heartbeat_updatesServiceRegistry() {
        agent.start("localhost", 8080, Map.of("az", "us-east-1a"));

        // Manually trigger a heartbeat via HeartbeatPublisher (package-private, same package)
        HeartbeatPublisher publisher = new HeartbeatPublisher(
            serviceRegistry, HostAgent.SERVICE_ID, HOST_ID, 60L);
        publisher.sendHeartbeat();

        List<ServiceInstance> healthy = serviceRegistry.getHealthyInstances(HostAgent.SERVICE_ID);
        assertTrue(
            healthy.stream().anyMatch(si -> si.instanceId().equals(HOST_ID)),
            "Agent should remain healthy after heartbeat"
        );

        agent.stop();
    }

    /**
     * Requirement 7.6: stop() deregisters the agent from the ServiceRegistry.
     */
    @Test
    void stop_deregistersAgentFromServiceRegistry() {
        agent.start("localhost", 8080, Map.of());
        agent.stop();

        List<ServiceInstance> instances = serviceRegistry.getAllInstances(HostAgent.SERVICE_ID);
        assertTrue(
            instances.stream().noneMatch(si -> si.instanceId().equals(HOST_ID)),
            "Agent should be deregistered after stop()"
        );
    }

    // ── Error handling ────────────────────────────────────────────────────────

    /**
     * Requirement 7.3: VMM failure stores an error state with DEGRADED health.
     */
    @Test
    void reconcile_vmmFailure_storesErrorState() {
        MockVMMConfig config = new MockVMMConfig().failOn("createVM", false);
        HostAgent failingAgent = new HostAgent(HOST_ID, new MockVMMProviderFactory(config), serviceRegistry);

        DesiredInstanceSpec desired = spec(1L, InstanceState.RUNNING);

        assertThrows(Exception.class, () -> failingAgent.reconcile(desired, null));

        ObservedInstanceState errorState = failingAgent.getObservedState(INSTANCE_ID);
        assertNotNull(errorState, "Error state should be stored after VMM failure");
        assertEquals("DEGRADED", errorState.health());
        assertNotNull(errorState.error());
    }

    // ── ReconciliationLoop shouldSkip ─────────────────────────────────────────

    /**
     * Requirement 7.4: shouldSkip returns false when current is null (first reconciliation).
     * Verified via reconcile behavior — state must be reported.
     */
    @Test
    void shouldSkip_nullCurrent_returnsFalse() {
        DesiredInstanceSpec desired = spec(1L, InstanceState.RUNNING);
        List<ObservedInstanceState> reported = new ArrayList<>();
        agent.setStateReporter(reported::add);

        agent.reconcile(desired, null);

        assertFalse(reported.isEmpty(), "Should not skip when current is null");
    }

    /**
     * Requirement 7.2: getHostId() returns the configured host identifier.
     */
    @Test
    void getHostId_returnsConfiguredHostId() {
        assertEquals(HOST_ID, agent.getHostId());
    }
}
