package com.mycloud.balancer;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link LoadBalancer}, {@link CircuitBreaker} and all {@link BalancingStrategy}
 * implementations.
 *
 * <p>Validates Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 7.8, 7.9, 7.10, 7.11
 */
class LoadBalancerTest {

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static ServiceInstance instance(String serviceId, String instanceId) {
        return new ServiceInstance(
                serviceId, instanceId,
                "localhost", 8080,
                "1.0.0", "/healthz",
                Map.of(), HealthStatus.HEALTHY);
    }

    private static ServiceRegistry registryWith(ServiceInstance... instances) {
        ServiceRegistry registry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000);
        for (ServiceInstance inst : instances) {
            registry.register(inst);
        }
        return registry;
    }

    // =========================================================================
    // RoundRobinStrategy (Req 7.1)
    // =========================================================================

    @Nested
    @DisplayName("RoundRobinStrategy — sequential distribution")
    class RoundRobinTests {

        private RoundRobinStrategy strategy;
        private List<ServiceInstance> instances;

        @BeforeEach
        void setUp() {
            strategy = new RoundRobinStrategy();
            instances = List.of(
                    instance("svc", "inst-1"),
                    instance("svc", "inst-2"),
                    instance("svc", "inst-3"));
        }

        @Test
        @DisplayName("Req 7.1 — first three calls cycle through all instances in order")
        void firstThreeCallsCycleThroughAllInstances() {
            ServiceInstance first  = strategy.select(instances, null);
            ServiceInstance second = strategy.select(instances, null);
            ServiceInstance third  = strategy.select(instances, null);

            assertNotEquals(first.instanceId(), second.instanceId());
            assertNotEquals(second.instanceId(), third.instanceId());
            assertNotEquals(first.instanceId(), third.instanceId());
        }

        @Test
        @DisplayName("Req 7.1 — fourth call wraps back to the first instance")
        void fourthCallWrapsBackToFirstInstance() {
            ServiceInstance first = strategy.select(instances, null);
            strategy.select(instances, null);
            strategy.select(instances, null);
            ServiceInstance fourth = strategy.select(instances, null);

            assertEquals(first.instanceId(), fourth.instanceId());
        }

        @Test
        @DisplayName("Req 7.1 — single instance is always returned")
        void singleInstanceIsAlwaysReturned() {
            List<ServiceInstance> single = List.of(instance("svc", "only"));

            assertEquals("only", strategy.select(single, null).instanceId());
            assertEquals("only", strategy.select(single, null).instanceId());
        }

        @Test
        @DisplayName("Req 7.1 — empty list returns null")
        void emptyListReturnsNull() {
            assertNull(strategy.select(List.of(), null));
        }

        @Test
        @DisplayName("Req 7.1 — requestKey is ignored (stateless key)")
        void requestKeyIsIgnored() {
            ServiceInstance withKey    = strategy.select(instances, "user-123");
            ServiceInstance withoutKey = strategy.select(instances, null);

            // Both calls advance the counter; they should be different instances
            assertNotEquals(withKey.instanceId(), withoutKey.instanceId());
        }
    }

    // =========================================================================
    // WeightedRoundRobinStrategy (Req 7.2)
    // =========================================================================

    @Nested
    @DisplayName("WeightedRoundRobinStrategy — proportional distribution")
    class WeightedRoundRobinTests {

        @Test
        @DisplayName("Req 7.2 — heavier instance receives proportionally more requests")
        void heavierInstanceReceivesMoreRequests() {
            ServiceInstance light = instance("svc", "light");
            ServiceInstance heavy = instance("svc", "heavy");
            List<ServiceInstance> instances = List.of(light, heavy);

            WeightedRoundRobinStrategy strategy = new WeightedRoundRobinStrategy(
                    Map.of("light", 1, "heavy", 3));

            int lightCount = 0;
            int heavyCount = 0;
            for (int i = 0; i < 4; i++) {
                ServiceInstance selected = strategy.select(instances, null);
                if ("light".equals(selected.instanceId())) lightCount++;
                else heavyCount++;
            }

            // In 4 calls with weights 1:3, heavy should get 3 and light should get 1
            assertEquals(1, lightCount);
            assertEquals(3, heavyCount);
        }

        @Test
        @DisplayName("Req 7.2 — equal weights produce round-robin distribution")
        void equalWeightsProduceRoundRobinDistribution() {
            ServiceInstance a = instance("svc", "a");
            ServiceInstance b = instance("svc", "b");
            List<ServiceInstance> instances = List.of(a, b);

            WeightedRoundRobinStrategy strategy = new WeightedRoundRobinStrategy(
                    Map.of("a", 1, "b", 1));

            ServiceInstance first  = strategy.select(instances, null);
            ServiceInstance second = strategy.select(instances, null);
            ServiceInstance third  = strategy.select(instances, null);

            assertNotEquals(first.instanceId(), second.instanceId());
            assertEquals(first.instanceId(), third.instanceId());
        }

        @Test
        @DisplayName("Req 7.2 — instance without explicit weight defaults to weight 1")
        void instanceWithoutExplicitWeightDefaultsToOne() {
            ServiceInstance a = instance("svc", "a");
            ServiceInstance b = instance("svc", "b");
            List<ServiceInstance> instances = List.of(a, b);

            // Only "a" has an explicit weight; "b" should default to 1
            WeightedRoundRobinStrategy strategy = new WeightedRoundRobinStrategy(
                    Map.of("a", 1));

            int aCount = 0;
            int bCount = 0;
            for (int i = 0; i < 2; i++) {
                ServiceInstance selected = strategy.select(instances, null);
                if ("a".equals(selected.instanceId())) aCount++;
                else bCount++;
            }

            assertEquals(1, aCount);
            assertEquals(1, bCount);
        }

        @Test
        @DisplayName("Req 7.2 — empty list returns null")
        void emptyListReturnsNull() {
            WeightedRoundRobinStrategy strategy = new WeightedRoundRobinStrategy(Map.of());
            assertNull(strategy.select(List.of(), null));
        }
    }

    // =========================================================================
    // LeastConnectionsStrategy (Req 7.3)
    // =========================================================================

    @Nested
    @DisplayName("LeastConnectionsStrategy — fewest active connections")
    class LeastConnectionsTests {

        private LeastConnectionsStrategy strategy;
        private ServiceInstance inst1;
        private ServiceInstance inst2;
        private ServiceInstance inst3;
        private List<ServiceInstance> instances;

        @BeforeEach
        void setUp() {
            strategy = new LeastConnectionsStrategy();
            inst1 = instance("svc", "inst-1");
            inst2 = instance("svc", "inst-2");
            inst3 = instance("svc", "inst-3");
            instances = List.of(inst1, inst2, inst3);
        }

        @Test
        @DisplayName("Req 7.3 — selects instance with zero connections when all are idle")
        void selectsFirstInstanceWhenAllIdle() {
            ServiceInstance selected = strategy.select(instances, null);

            assertNotNull(selected);
        }

        @Test
        @DisplayName("Req 7.3 — selects instance with fewest connections")
        void selectsInstanceWithFewestConnections() {
            strategy.incrementConnections("inst-1");
            strategy.incrementConnections("inst-1");
            strategy.incrementConnections("inst-2");
            // inst-3 has 0 connections

            ServiceInstance selected = strategy.select(instances, null);

            assertEquals("inst-3", selected.instanceId());
        }

        @Test
        @DisplayName("Req 7.3 — after decrement, previously busy instance becomes preferred")
        void afterDecrementPreviouslyBusyInstanceBecomesPreferred() {
            strategy.incrementConnections("inst-1");
            strategy.incrementConnections("inst-2");
            strategy.incrementConnections("inst-3");
            strategy.decrementConnections("inst-1");
            strategy.decrementConnections("inst-1"); // inst-1 now at 0 (floor)

            ServiceInstance selected = strategy.select(instances, null);

            assertEquals("inst-1", selected.instanceId());
        }

        @Test
        @DisplayName("Req 7.3 — connection count does not go below zero")
        void connectionCountDoesNotGoBelowZero() {
            strategy.decrementConnections("inst-1");
            strategy.decrementConnections("inst-1");

            assertEquals(0, strategy.getConnectionCount("inst-1"));
        }

        @Test
        @DisplayName("Req 7.3 — empty list returns null")
        void emptyListReturnsNull() {
            assertNull(strategy.select(List.of(), null));
        }
    }

    // =========================================================================
    // ConsistentHashingStrategy (Req 7.4)
    // =========================================================================

    @Nested
    @DisplayName("ConsistentHashingStrategy — same key maps to same instance")
    class ConsistentHashingTests {

        private ConsistentHashingStrategy strategy;
        private List<ServiceInstance> instances;

        @BeforeEach
        void setUp() {
            strategy = new ConsistentHashingStrategy();
            instances = List.of(
                    instance("svc", "inst-1"),
                    instance("svc", "inst-2"),
                    instance("svc", "inst-3"));
        }

        @Test
        @DisplayName("Req 7.4 — same key always maps to the same instance")
        void sameKeyAlwaysMapsToSameInstance() {
            String key = "user-session-42";

            ServiceInstance first  = strategy.select(instances, key);
            ServiceInstance second = strategy.select(instances, key);
            ServiceInstance third  = strategy.select(instances, key);

            assertEquals(first.instanceId(), second.instanceId());
            assertEquals(second.instanceId(), third.instanceId());
        }

        @Test
        @DisplayName("Req 7.4 — different keys may map to different instances")
        void differentKeysMayMapToDifferentInstances() {
            // With 3 instances and many keys, at least two keys should map to different instances
            boolean foundDifferent = false;
            String referenceKey = "key-0";
            ServiceInstance reference = strategy.select(instances, referenceKey);

            for (int i = 1; i <= 20; i++) {
                ServiceInstance candidate = strategy.select(instances, "key-" + i);
                if (!candidate.instanceId().equals(reference.instanceId())) {
                    foundDifferent = true;
                    break;
                }
            }

            assertTrue(foundDifferent, "Different keys should map to different instances");
        }

        @Test
        @DisplayName("Req 7.4 — null key is handled without exception")
        void nullKeyIsHandledWithoutException() {
            assertDoesNotThrow(() -> strategy.select(instances, null));
        }

        @Test
        @DisplayName("Req 7.4 — single instance always selected regardless of key")
        void singleInstanceAlwaysSelected() {
            List<ServiceInstance> single = List.of(instance("svc", "only"));

            assertEquals("only", strategy.select(single, "any-key").instanceId());
            assertEquals("only", strategy.select(single, "other-key").instanceId());
        }

        @Test
        @DisplayName("Req 7.4 — empty list returns null")
        void emptyListReturnsNull() {
            assertNull(strategy.select(List.of(), "key"));
        }
    }

    // =========================================================================
    // LoadBalancer — ServiceRegistry integration (Req 7.5, 7.6)
    // =========================================================================

    @Nested
    @DisplayName("LoadBalancer — ServiceRegistry integration")
    class LoadBalancerRoutingTests {

        @Test
        @DisplayName("Req 7.5 — route returns a healthy instance from the registry")
        void routeReturnsHealthyInstanceFromRegistry() throws ServiceUnavailableException {
            ServiceInstance inst = instance("svc-a", "inst-1");
            ServiceRegistry registry = registryWith(inst);
            LoadBalancer lb = new LoadBalancer(registry, new RoundRobinStrategy());

            ServiceInstance routed = lb.route("svc-a", null);

            assertEquals("inst-1", routed.instanceId());
        }

        @Test
        @DisplayName("Req 7.5 — route queries registry for healthy instances only")
        void routeQueriesRegistryForHealthyInstancesOnly() throws ServiceUnavailableException {
            ServiceRegistry registry = registryWith(
                    instance("svc-a", "inst-1"),
                    instance("svc-a", "inst-2"));
            LoadBalancer lb = new LoadBalancer(registry, new RoundRobinStrategy());

            // Both instances are healthy; route should succeed
            ServiceInstance routed = lb.route("svc-a", null);

            assertNotNull(routed);
        }

        @Test
        @DisplayName("Req 7.6 — route throws ServiceUnavailableException when no healthy instance")
        void routeThrowsWhenNoHealthyInstance() {
            ServiceRegistry emptyRegistry = registryWith(); // no instances
            LoadBalancer lb = new LoadBalancer(emptyRegistry, new RoundRobinStrategy());

            assertThrows(ServiceUnavailableException.class,
                    () -> lb.route("svc-a", null));
        }

        @Test
        @DisplayName("Req 7.6 — ServiceUnavailableException carries the service name")
        void serviceUnavailableExceptionCarriesServiceName() {
            ServiceRegistry emptyRegistry = registryWith();
            LoadBalancer lb = new LoadBalancer(emptyRegistry, new RoundRobinStrategy());

            ServiceUnavailableException ex = assertThrows(ServiceUnavailableException.class,
                    () -> lb.route("my-service", null));

            assertEquals("my-service", ex.getServiceName());
        }

        @Test
        @DisplayName("Req 7.6 — route throws 503 when all circuit breakers are OPEN")
        void routeThrows503WhenAllCircuitBreakersOpen() {
            ServiceInstance inst = instance("svc-a", "inst-1");
            ServiceRegistry registry = registryWith(inst);
            // threshold=1 so a single failure opens the circuit
            LoadBalancer lb = new LoadBalancer(registry, new RoundRobinStrategy(), 1, 60_000);

            lb.recordFailure(inst); // opens the circuit

            assertThrows(ServiceUnavailableException.class,
                    () -> lb.route("svc-a", null));
        }

        @Test
        @DisplayName("route rejects null serviceName")
        void routeRejectsNullServiceName() {
            LoadBalancer lb = new LoadBalancer(registryWith(), new RoundRobinStrategy());

            assertThrows(NullPointerException.class, () -> lb.route(null, null));
        }
    }

    // =========================================================================
    // CircuitBreaker — state transitions (Req 7.7, 7.8, 7.9, 7.10, 7.11)
    // =========================================================================

    @Nested
    @DisplayName("CircuitBreaker — state transitions")
    class CircuitBreakerTests {

        @Test
        @DisplayName("Req 7.7 — new CircuitBreaker starts in CLOSED state")
        void newCircuitBreakerStartsInClosedState() {
            CircuitBreaker cb = new CircuitBreaker(3, 1000);

            assertEquals(CircuitState.CLOSED, cb.getState());
        }

        @Test
        @DisplayName("Req 7.7 — CLOSED state allows requests")
        void closedStateAllowsRequests() {
            CircuitBreaker cb = new CircuitBreaker(3, 1000);

            assertTrue(cb.allowRequest());
        }

        @Test
        @DisplayName("Req 7.8 — CLOSED→OPEN when failure threshold is reached")
        void closedToOpenWhenFailureThresholdReached() {
            CircuitBreaker cb = new CircuitBreaker(3, 1000);

            cb.recordFailure();
            cb.recordFailure();
            assertEquals(CircuitState.CLOSED, cb.getState(), "Should still be CLOSED after 2 failures");

            cb.recordFailure(); // 3rd failure reaches threshold
            assertEquals(CircuitState.OPEN, cb.getState());
        }

        @Test
        @DisplayName("Req 7.8 — OPEN state blocks requests")
        void openStateBlocksRequests() {
            CircuitBreaker cb = new CircuitBreaker(1, 60_000); // long timeout so it stays OPEN

            cb.recordFailure(); // opens the circuit

            assertFalse(cb.allowRequest());
        }

        @Test
        @DisplayName("Req 7.9 — OPEN→HALF_OPEN after recovery timeout elapses")
        void openToHalfOpenAfterRecoveryTimeout() throws InterruptedException {
            CircuitBreaker cb = new CircuitBreaker(1, 50); // 50 ms recovery

            cb.recordFailure(); // opens the circuit
            assertEquals(CircuitState.OPEN, cb.getState());

            Thread.sleep(100); // wait past recovery timeout
            cb.allowRequest(); // triggers the OPEN→HALF_OPEN transition

            assertEquals(CircuitState.HALF_OPEN, cb.getState());
        }

        @Test
        @DisplayName("Req 7.9 — OPEN does not transition to HALF_OPEN before timeout")
        void openDoesNotTransitionBeforeTimeout() {
            CircuitBreaker cb = new CircuitBreaker(1, 60_000); // very long timeout

            cb.recordFailure(); // opens the circuit
            cb.allowRequest();  // should NOT transition yet

            assertEquals(CircuitState.OPEN, cb.getState());
        }

        @Test
        @DisplayName("Req 7.10 — HALF_OPEN→CLOSED on successful test request")
        void halfOpenToClosedOnSuccess() throws InterruptedException {
            CircuitBreaker cb = new CircuitBreaker(1, 50);

            cb.recordFailure();
            Thread.sleep(100);
            cb.allowRequest(); // transitions to HALF_OPEN

            cb.recordSuccess(); // test request succeeds

            assertEquals(CircuitState.CLOSED, cb.getState());
        }

        @Test
        @DisplayName("Req 7.10 — CLOSED state allows requests after recovery")
        void closedStateAllowsRequestsAfterRecovery() throws InterruptedException {
            CircuitBreaker cb = new CircuitBreaker(1, 50);

            cb.recordFailure();
            Thread.sleep(100);
            cb.allowRequest(); // HALF_OPEN
            cb.recordSuccess(); // CLOSED

            assertTrue(cb.allowRequest());
        }

        @Test
        @DisplayName("Req 7.11 — HALF_OPEN→OPEN when test request fails")
        void halfOpenToOpenOnFailure() throws InterruptedException {
            CircuitBreaker cb = new CircuitBreaker(1, 50);

            cb.recordFailure();
            Thread.sleep(100);
            cb.allowRequest(); // transitions to HALF_OPEN

            cb.recordFailure(); // test request fails

            assertEquals(CircuitState.OPEN, cb.getState());
        }

        @Test
        @DisplayName("Req 7.11 — after HALF_OPEN→OPEN, recovery timer restarts")
        void afterHalfOpenToOpenRecoveryTimerRestarts() throws InterruptedException {
            CircuitBreaker cb = new CircuitBreaker(1, 50);

            cb.recordFailure();
            Thread.sleep(100);
            cb.allowRequest(); // HALF_OPEN
            cb.recordFailure(); // back to OPEN

            // Immediately after returning to OPEN, should still block
            assertFalse(cb.allowRequest());

            // After waiting again, should transition to HALF_OPEN
            Thread.sleep(100);
            assertTrue(cb.allowRequest());
            assertEquals(CircuitState.HALF_OPEN, cb.getState());
        }

        @Test
        @DisplayName("success in CLOSED state does not change state")
        void successInClosedStateDoesNotChangeState() {
            CircuitBreaker cb = new CircuitBreaker(3, 1000);

            cb.recordSuccess();

            assertEquals(CircuitState.CLOSED, cb.getState());
        }

        @Test
        @DisplayName("constructor rejects non-positive failureThreshold")
        void constructorRejectsNonPositiveFailureThreshold() {
            assertThrows(IllegalArgumentException.class, () -> new CircuitBreaker(0, 1000));
        }

        @Test
        @DisplayName("constructor rejects negative recoveryTimeoutMs")
        void constructorRejectsNegativeRecoveryTimeout() {
            assertThrows(IllegalArgumentException.class, () -> new CircuitBreaker(3, -1));
        }
    }

    // =========================================================================
    // LoadBalancer — CircuitBreaker integration (Req 7.7, 7.8, 7.9, 7.10, 7.11)
    // =========================================================================

    @Nested
    @DisplayName("LoadBalancer — CircuitBreaker integration")
    class LoadBalancerCircuitBreakerTests {

        @Test
        @DisplayName("Req 7.7 — LoadBalancer creates a CircuitBreaker per instance")
        void loadBalancerCreatesCircuitBreakerPerInstance() {
            ServiceInstance inst = instance("svc", "inst-1");
            ServiceRegistry registry = registryWith(inst);
            LoadBalancer lb = new LoadBalancer(registry, new RoundRobinStrategy());

            CircuitBreaker cb = lb.getCircuitBreaker("inst-1");

            assertNotNull(cb);
            assertEquals(CircuitState.CLOSED, cb.getState());
        }

        @Test
        @DisplayName("Req 7.8 — instance is excluded from routing when its circuit is OPEN")
        void instanceExcludedFromRoutingWhenCircuitOpen() {
            ServiceInstance inst1 = instance("svc", "inst-1");
            ServiceInstance inst2 = instance("svc", "inst-2");
            ServiceRegistry registry = registryWith(inst1, inst2);
            LoadBalancer lb = new LoadBalancer(registry, new RoundRobinStrategy(), 1, 60_000);

            lb.recordFailure(inst1); // opens inst-1's circuit

            // All routes should go to inst-2 now
            for (int i = 0; i < 5; i++) {
                ServiceInstance routed = assertDoesNotThrow(() -> lb.route("svc", null));
                assertEquals("inst-2", routed.instanceId());
            }
        }

        @Test
        @DisplayName("Req 7.10 — instance is re-included after circuit recovers to CLOSED")
        void instanceReincludedAfterCircuitRecoversToClosed() throws InterruptedException {
            ServiceInstance inst = instance("svc", "inst-1");
            ServiceRegistry registry = registryWith(inst);
            LoadBalancer lb = new LoadBalancer(registry, new RoundRobinStrategy(), 1, 50);

            lb.recordFailure(inst); // opens the circuit
            Thread.sleep(100);      // wait for recovery timeout

            // allowRequest() inside route() will transition OPEN→HALF_OPEN
            ServiceInstance routed = assertDoesNotThrow(() -> lb.route("svc", null));
            assertEquals("inst-1", routed.instanceId());

            lb.recordSuccess(inst); // HALF_OPEN→CLOSED
            assertEquals(CircuitState.CLOSED, lb.getCircuitBreaker("inst-1").getState());
        }

        @Test
        @DisplayName("Req 7.11 — circuit returns to OPEN after failed probe in HALF_OPEN")
        void circuitReturnsToOpenAfterFailedProbeInHalfOpen() throws Exception {
            ServiceInstance inst = instance("svc", "inst-1");
            ServiceRegistry registry = registryWith(inst);
            LoadBalancer lb = new LoadBalancer(registry, new RoundRobinStrategy(), 1, 50);

            lb.recordFailure(inst); // CLOSED→OPEN
            Thread.sleep(100);      // wait for recovery timeout

            lb.route("svc", null);  // OPEN→HALF_OPEN (probe allowed)
            lb.recordFailure(inst); // HALF_OPEN→OPEN

            assertEquals(CircuitState.OPEN, lb.getCircuitBreaker("inst-1").getState());
        }
    }

    // =========================================================================
    // LoadBalancer — constructor validation
    // =========================================================================

    @Nested
    @DisplayName("LoadBalancer — constructor validation")
    class LoadBalancerConstructorTests {

        @Test
        @DisplayName("constructor rejects null serviceRegistry")
        void constructorRejectsNullServiceRegistry() {
            assertThrows(NullPointerException.class,
                    () -> new LoadBalancer(null, new RoundRobinStrategy()));
        }

        @Test
        @DisplayName("constructor rejects null strategy")
        void constructorRejectsNullStrategy() {
            assertThrows(NullPointerException.class,
                    () -> new LoadBalancer(registryWith(), null));
        }

        @Test
        @DisplayName("constructor rejects non-positive failureThreshold")
        void constructorRejectsNonPositiveFailureThreshold() {
            assertThrows(IllegalArgumentException.class,
                    () -> new LoadBalancer(registryWith(), new RoundRobinStrategy(), 0, 1000));
        }

        @Test
        @DisplayName("constructor rejects negative recoveryTimeoutMs")
        void constructorRejectsNegativeRecoveryTimeout() {
            assertThrows(IllegalArgumentException.class,
                    () -> new LoadBalancer(registryWith(), new RoundRobinStrategy(), 1, -1));
        }
    }
}
