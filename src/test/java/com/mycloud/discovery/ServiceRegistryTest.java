package com.mycloud.discovery;

import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link ServiceRegistry} and {@link HealthChecker}.
 *
 * <p>Validates Requirements: 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.9, 5.10, 5.11
 */
class ServiceRegistryTest {

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static ServiceInstance instance(String serviceId, String instanceId) {
        return new ServiceInstance(
                serviceId, instanceId,
                "localhost", 8080,
                "1.0.0", "/healthz",
                Map.of(), HealthStatus.HEALTHY);
    }

    private static ServiceInstance instance(String serviceId, String instanceId,
                                            Map<String, String> metadata) {
        return new ServiceInstance(
                serviceId, instanceId,
                "localhost", 8080,
                "1.0.0", "/healthz",
                metadata, HealthStatus.HEALTHY);
    }

    private ServiceRegistry newRegistry(long heartbeatTimeoutMs) {
        return new ServiceRegistry(new InMemoryServiceInstanceRepository(), heartbeatTimeoutMs);
    }

    // ── Capturing observer ────────────────────────────────────────────────────

    /** Simple observer that records every event it receives. */
    static class CapturingObserver implements TopologyObserver {
        final List<TopologyEvent> events = new ArrayList<>();

        @Override
        public void onTopologyChange(TopologyEvent event) {
            events.add(event);
        }

        TopologyEvent.EventType lastType() {
            return events.get(events.size() - 1).type();
        }

        ServiceInstance lastInstance() {
            return events.get(events.size() - 1).instance();
        }
    }

    // =========================================================================
    // Registration and deregistration (Req 5.1, 5.4, 5.5)
    // =========================================================================

    @Nested
    @DisplayName("Registration and deregistration")
    class RegistrationTests {

        private ServiceRegistry registry;

        @BeforeEach
        void setUp() {
            registry = newRegistry(30_000);
        }

        @Test
        @DisplayName("Req 5.1 — registered instance appears in the healthy pool")
        void registeredInstanceAppearsInHealthyPool() {
            ServiceInstance inst = instance("svc-a", "inst-1");

            registry.register(inst);

            List<ServiceInstance> healthy = registry.getHealthyInstances("svc-a");
            assertEquals(1, healthy.size());
            assertEquals("inst-1", healthy.get(0).instanceId());
        }

        @Test
        @DisplayName("Req 5.5 — multiple instances of the same service are all catalogued")
        void multipleInstancesOfSameServiceAreCatalogued() {
            registry.register(instance("svc-a", "inst-1"));
            registry.register(instance("svc-a", "inst-2"));
            registry.register(instance("svc-a", "inst-3"));

            assertEquals(3, registry.getAllInstances("svc-a").size());
        }

        @Test
        @DisplayName("Req 5.4 — deregistered instance is removed from the pool")
        void deregisteredInstanceIsRemovedFromPool() {
            registry.register(instance("svc-a", "inst-1"));

            registry.deregister("svc-a", "inst-1");

            assertTrue(registry.getHealthyInstances("svc-a").isEmpty());
        }

        @Test
        @DisplayName("Req 5.4 — deregistering one instance does not affect others")
        void deregisteringOneInstanceDoesNotAffectOthers() {
            registry.register(instance("svc-a", "inst-1"));
            registry.register(instance("svc-a", "inst-2"));

            registry.deregister("svc-a", "inst-1");

            List<ServiceInstance> remaining = registry.getAllInstances("svc-a");
            assertEquals(1, remaining.size());
            assertEquals("inst-2", remaining.get(0).instanceId());
        }

        @Test
        @DisplayName("deregistering a non-existent instance is a no-op")
        void deregisteringNonExistentInstanceIsNoOp() {
            assertDoesNotThrow(() -> registry.deregister("svc-a", "ghost-inst"));
        }

        @Test
        @DisplayName("register rejects null instance")
        void registerRejectsNullInstance() {
            assertThrows(NullPointerException.class, () -> registry.register(null));
        }

        @Test
        @DisplayName("Req 5.5 — catalogue is queryable by service name")
        void catalogueIsQueryableByServiceName() {
            registry.register(instance("svc-a", "inst-1"));
            registry.register(instance("svc-b", "inst-2"));

            assertEquals(1, registry.getAllInstances("svc-a").size());
            assertEquals(1, registry.getAllInstances("svc-b").size());
        }

        @Test
        @DisplayName("Req 5.5 — catalogue is queryable by metadata tags")
        void catalogueIsQueryableByTags() {
            registry.register(instance("svc-a", "inst-1", Map.of("region", "us-east")));
            registry.register(instance("svc-a", "inst-2", Map.of("region", "eu-west")));

            List<ServiceInstance> usEast = registry.findByTags(Map.of("region", "us-east"));

            assertEquals(1, usEast.size());
            assertEquals("inst-1", usEast.get(0).instanceId());
        }

        @Test
        @DisplayName("Req 5.6 — getHealthyInstances returns only HEALTHY instances")
        void getHealthyInstancesReturnsOnlyHealthyOnes() throws InterruptedException {
            ServiceRegistry shortTimeout = new ServiceRegistry(
                    new InMemoryServiceInstanceRepository(), 50);
            shortTimeout.register(instance("svc-a", "inst-1"));
            shortTimeout.register(instance("svc-a", "inst-2"));

            Thread.sleep(100); // exceed the 50 ms timeout
            shortTimeout.evictStaleInstances(); // marks both unhealthy

            List<ServiceInstance> healthy = shortTimeout.getHealthyInstances("svc-a");

            assertTrue(healthy.isEmpty(), "No instance should be healthy after timeout eviction");
        }
    }

    // =========================================================================
    // Heartbeat and expiration timeout (Req 5.2, 5.3)
    // =========================================================================

    @Nested
    @DisplayName("Heartbeat and expiration timeout")
    class HeartbeatTests {

        @Test
        @DisplayName("Req 5.2 — heartbeat keeps instance alive past the timeout window")
        void heartbeatKeepsInstanceAlive() throws InterruptedException {
            ServiceRegistry registry = newRegistry(100); // 100 ms timeout
            registry.register(instance("svc-a", "inst-1"));

            // Send heartbeat before timeout expires
            Thread.sleep(50);
            registry.heartbeat("svc-a", "inst-1");

            // Wait past the original registration time but within the refreshed window
            Thread.sleep(80);
            registry.evictStaleInstances();

            List<ServiceInstance> healthy = registry.getHealthyInstances("svc-a");
            assertEquals(1, healthy.size(), "Instance should still be healthy after heartbeat");
        }

        @Test
        @DisplayName("Req 5.3 — instance is marked UNHEALTHY after heartbeat timeout")
        void instanceIsMarkedUnhealthyAfterTimeout() throws InterruptedException {
            ServiceRegistry registry = newRegistry(50); // 50 ms timeout
            registry.register(instance("svc-a", "inst-1"));

            Thread.sleep(100); // exceed timeout
            registry.evictStaleInstances();

            List<ServiceInstance> healthy = registry.getHealthyInstances("svc-a");
            assertTrue(healthy.isEmpty(), "Instance should be unhealthy after timeout");
        }

        @Test
        @DisplayName("Req 5.3 — stale instance is removed from the active pool")
        void staleInstanceIsRemovedFromActivePool() throws InterruptedException {
            ServiceRegistry registry = newRegistry(50);
            registry.register(instance("svc-a", "inst-1"));

            Thread.sleep(100);
            registry.evictStaleInstances();

            List<ServiceInstance> byStatus = registry.findByStatus("svc-a", HealthStatus.UNHEALTHY);
            assertEquals(1, byStatus.size());
        }

        @Test
        @DisplayName("Req 5.2 — heartbeat on unknown instance throws IllegalArgumentException")
        void heartbeatOnUnknownInstanceThrows() {
            ServiceRegistry registry = newRegistry(30_000);

            assertThrows(IllegalArgumentException.class,
                    () -> registry.heartbeat("svc-a", "ghost-inst"));
        }

        @Test
        @DisplayName("Req 5.2 — heartbeat restores UNHEALTHY instance to HEALTHY")
        void heartbeatRestoresUnhealthyInstanceToHealthy() throws InterruptedException {
            ServiceRegistry registry = newRegistry(50);
            registry.register(instance("svc-a", "inst-1"));

            Thread.sleep(100);
            registry.evictStaleInstances(); // marks as UNHEALTHY

            registry.heartbeat("svc-a", "inst-1"); // should restore to HEALTHY

            List<ServiceInstance> healthy = registry.getHealthyInstances("svc-a");
            assertEquals(1, healthy.size());
        }
    }

    // =========================================================================
    // Observer notification on topology events (Req 5.11)
    // =========================================================================

    @Nested
    @DisplayName("Observer notification on topology events")
    class ObserverTests {

        private ServiceRegistry registry;
        private CapturingObserver observer;

        @BeforeEach
        void setUp() {
            registry = newRegistry(30_000);
            observer = new CapturingObserver();
            registry.addObserver(observer);
        }

        @Test
        @DisplayName("Req 5.11 — REGISTERED event is emitted when an instance is registered")
        void registeredEventIsEmittedOnRegister() {
            registry.register(instance("svc-a", "inst-1"));

            assertEquals(1, observer.events.size());
            assertEquals(TopologyEvent.EventType.REGISTERED, observer.lastType());
            assertEquals("inst-1", observer.lastInstance().instanceId());
        }

        @Test
        @DisplayName("Req 5.11 — DEREGISTERED event is emitted when an instance is deregistered")
        void deregisteredEventIsEmittedOnDeregister() {
            registry.register(instance("svc-a", "inst-1"));
            observer.events.clear();

            registry.deregister("svc-a", "inst-1");

            assertEquals(1, observer.events.size());
            assertEquals(TopologyEvent.EventType.DEREGISTERED, observer.lastType());
        }

        @Test
        @DisplayName("Req 5.11 — HEALTH_CHANGED event is emitted when instance becomes stale")
        void healthChangedEventIsEmittedOnEviction() throws InterruptedException {
            ServiceRegistry shortRegistry = new ServiceRegistry(
                    new InMemoryServiceInstanceRepository(), 50);
            shortRegistry.addObserver(observer);
            shortRegistry.register(instance("svc-a", "inst-1"));
            observer.events.clear();

            Thread.sleep(100);
            shortRegistry.evictStaleInstances();

            assertTrue(observer.events.stream()
                    .anyMatch(e -> e.type() == TopologyEvent.EventType.HEALTH_CHANGED),
                    "HEALTH_CHANGED event must be emitted on eviction");
        }

        @Test
        @DisplayName("Req 5.11 — HEALTH_CHANGED event is emitted when heartbeat restores health")
        void healthChangedEventIsEmittedOnHeartbeatRestore() throws InterruptedException {
            ServiceRegistry shortRegistry = new ServiceRegistry(
                    new InMemoryServiceInstanceRepository(), 50);
            shortRegistry.addObserver(observer);
            shortRegistry.register(instance("svc-a", "inst-1"));
            Thread.sleep(100);
            shortRegistry.evictStaleInstances(); // marks UNHEALTHY
            observer.events.clear();

            shortRegistry.heartbeat("svc-a", "inst-1");

            assertEquals(1, observer.events.size());
            assertEquals(TopologyEvent.EventType.HEALTH_CHANGED, observer.lastType());
            assertEquals(HealthStatus.HEALTHY, observer.lastInstance().status());
        }

        @Test
        @DisplayName("Req 5.11 — multiple observers all receive the same event")
        void multipleObserversAllReceiveEvent() {
            CapturingObserver second = new CapturingObserver();
            registry.addObserver(second);

            registry.register(instance("svc-a", "inst-1"));

            assertEquals(1, observer.events.size());
            assertEquals(1, second.events.size());
            assertEquals(observer.lastType(), second.lastType());
        }

        @Test
        @DisplayName("Req 5.11 — removed observer no longer receives events")
        void removedObserverNoLongerReceivesEvents() {
            registry.removeObserver(observer);

            registry.register(instance("svc-a", "inst-1"));

            assertTrue(observer.events.isEmpty(), "Removed observer must not receive events");
        }

        @Test
        @DisplayName("Req 5.11 — deregistering non-existent instance emits no event")
        void deregisteringNonExistentInstanceEmitsNoEvent() {
            registry.deregister("svc-a", "ghost-inst");

            assertTrue(observer.events.isEmpty());
        }

        @Test
        @DisplayName("Req 5.11 — topology event carries a non-zero timestamp")
        void topologyEventCarriesTimestamp() {
            registry.register(instance("svc-a", "inst-1"));

            assertTrue(observer.lastType() == TopologyEvent.EventType.REGISTERED);
            assertTrue(observer.events.get(0).timestamp() > 0);
        }
    }

    // =========================================================================
    // HealthChecker — instance removal after consecutive failures (Req 5.9, 5.10)
    // =========================================================================

    @Nested
    @DisplayName("HealthChecker — consecutive failure removal")
    class HealthCheckerTests {

        /**
         * A HealthChecker subclass that overrides {@code probe()} so tests
         * never make real HTTP connections.
         */
        static class ControllableHealthChecker extends HealthChecker {

            private final ConcurrentHashMap<String, HealthStatus> probeResults =
                    new ConcurrentHashMap<>();

            ControllableHealthChecker(ServiceRegistry registry, int failureThreshold) {
                super(registry, 1000, failureThreshold);
            }

            void setProbeResult(String instanceId, HealthStatus status) {
                probeResults.put(instanceId, status);
            }

            @Override
            public HealthStatus probe(ServiceInstance instance) {
                return probeResults.getOrDefault(instance.instanceId(), HealthStatus.HEALTHY);
            }
        }

        private ServiceRegistry registry;
        private ControllableHealthChecker checker;

        @BeforeEach
        void setUp() {
            registry = newRegistry(30_000);
        }

        @Test
        @DisplayName("Req 5.9 — healthy probe resets consecutive failure counter")
        void healthyProbeResetsFailureCounter() {
            checker = new ControllableHealthChecker(registry, 3);
            registry.register(instance("svc-a", "inst-1"));

            checker.setProbeResult("inst-1", HealthStatus.UNHEALTHY);
            checker.run(); // 1 failure
            checker.setProbeResult("inst-1", HealthStatus.HEALTHY);
            checker.run(); // reset

            assertEquals(0, checker.getConsecutiveFailures("inst-1"));
        }

        @Test
        @DisplayName("Req 5.10 — instance is deregistered after N consecutive failures")
        void instanceIsDeregisteredAfterNConsecutiveFailures() {
            checker = new ControllableHealthChecker(registry, 3);
            registry.register(instance("svc-a", "inst-1"));
            checker.setProbeResult("inst-1", HealthStatus.UNHEALTHY);

            checker.run(); // failure 1
            checker.run(); // failure 2
            checker.run(); // failure 3 → deregister

            assertTrue(registry.getAllInstances("svc-a").isEmpty(),
                    "Instance must be deregistered after 3 consecutive failures");
        }

        @Test
        @DisplayName("Req 5.10 — instance is NOT deregistered before reaching the threshold")
        void instanceIsNotDeregisteredBeforeThreshold() {
            checker = new ControllableHealthChecker(registry, 3);
            registry.register(instance("svc-a", "inst-1"));
            checker.setProbeResult("inst-1", HealthStatus.UNHEALTHY);

            checker.run(); // failure 1
            checker.run(); // failure 2

            assertFalse(registry.getAllInstances("svc-a").isEmpty(),
                    "Instance must still be registered before threshold is reached");
        }

        @Test
        @DisplayName("Req 5.10 — failure counter resets after a successful probe")
        void failureCounterResetsAfterSuccessfulProbe() {
            checker = new ControllableHealthChecker(registry, 3);
            registry.register(instance("svc-a", "inst-1"));

            checker.setProbeResult("inst-1", HealthStatus.UNHEALTHY);
            checker.run(); // failure 1
            checker.run(); // failure 2

            checker.setProbeResult("inst-1", HealthStatus.HEALTHY);
            checker.run(); // success → reset

            checker.setProbeResult("inst-1", HealthStatus.UNHEALTHY);
            checker.run(); // failure 1 again
            checker.run(); // failure 2 again

            // Still below threshold (3), so instance must still be registered
            assertFalse(registry.getAllInstances("svc-a").isEmpty());
        }

        @Test
        @DisplayName("Req 5.10 — deregistration emits DEREGISTERED topology event")
        void deregistrationEmitsTopologyEvent() {
            checker = new ControllableHealthChecker(registry, 2);
            CapturingObserver observer = new CapturingObserver();
            registry.addObserver(observer);
            registry.register(instance("svc-a", "inst-1"));
            observer.events.clear();

            checker.setProbeResult("inst-1", HealthStatus.UNHEALTHY);
            checker.run(); // failure 1
            checker.run(); // failure 2 → deregister

            assertTrue(observer.events.stream()
                    .anyMatch(e -> e.type() == TopologyEvent.EventType.DEREGISTERED),
                    "DEREGISTERED event must be emitted after health-check-driven removal");
        }

        @Test
        @DisplayName("Req 5.9 — healthy instances are not deregistered")
        void healthyInstancesAreNotDeregistered() {
            checker = new ControllableHealthChecker(registry, 2);
            registry.register(instance("svc-a", "inst-1"));
            // default probe result is HEALTHY

            checker.run();
            checker.run();
            checker.run();

            assertFalse(registry.getAllInstances("svc-a").isEmpty(),
                    "Healthy instance must never be deregistered by the health checker");
        }

        @Test
        @DisplayName("Req 5.10 — only the failing instance is deregistered, others remain")
        void onlyFailingInstanceIsDeregistered() {
            checker = new ControllableHealthChecker(registry, 2);
            registry.register(instance("svc-a", "inst-1"));
            registry.register(instance("svc-a", "inst-2"));

            checker.setProbeResult("inst-1", HealthStatus.UNHEALTHY);
            // inst-2 stays HEALTHY (default)

            checker.run(); // inst-1: failure 1
            checker.run(); // inst-1: failure 2 → deregister

            List<ServiceInstance> remaining = registry.getAllInstances("svc-a");
            assertEquals(1, remaining.size());
            assertEquals("inst-2", remaining.get(0).instanceId());
        }

        @Test
        @DisplayName("Req 5.9 — getProbeIntervalMs returns configured value")
        void getProbeIntervalMsReturnsConfiguredValue() {
            HealthChecker hc = new HealthChecker(newRegistry(30_000), 5000, 3);

            assertEquals(5000, hc.getProbeIntervalMs());
        }

        @Test
        @DisplayName("Req 5.9 — getFailureThreshold returns configured value")
        void getFailureThresholdReturnsConfiguredValue() {
            HealthChecker hc = new HealthChecker(newRegistry(30_000), 5000, 5);

            assertEquals(5, hc.getFailureThreshold());
        }

        @Test
        @DisplayName("constructor rejects non-positive probeIntervalMs")
        void constructorRejectsNonPositiveProbeInterval() {
            assertThrows(IllegalArgumentException.class,
                    () -> new HealthChecker(newRegistry(30_000), 0, 3));
        }

        @Test
        @DisplayName("constructor rejects non-positive failureThreshold")
        void constructorRejectsNonPositiveFailureThreshold() {
            assertThrows(IllegalArgumentException.class,
                    () -> new HealthChecker(newRegistry(30_000), 1000, 0));
        }
    }

    // =========================================================================
    // ServiceRegistry — constructor validation
    // =========================================================================

    @Nested
    @DisplayName("ServiceRegistry — constructor validation")
    class ConstructorValidationTests {

        @Test
        @DisplayName("constructor rejects null repository")
        void constructorRejectsNullRepository() {
            assertThrows(NullPointerException.class,
                    () -> new ServiceRegistry(null, 30_000));
        }

        @Test
        @DisplayName("constructor rejects non-positive heartbeat timeout")
        void constructorRejectsNonPositiveHeartbeatTimeout() {
            assertThrows(IllegalArgumentException.class,
                    () -> new ServiceRegistry(new InMemoryServiceInstanceRepository(), 0));
        }
    }
}
