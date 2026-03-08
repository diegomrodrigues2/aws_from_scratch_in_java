package com.mycloud.compute.health;

import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.compute.instance.*;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;
import com.mycloud.compute.lifecycle.LifecycleObserver;
import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.compute.network.ENI;
import com.mycloud.compute.repository.InMemoryInstanceRepository;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Image;
import com.mycloud.compute.storage.Volume;
import com.mycloud.compute.storage.VolumeState;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link HealthMonitor} and {@link ZombieDetector}.
 * Requirements: 12.2, 12.3, 12.5, 12.6
 */
class HealthMonitorTest {

    private static final String ACCOUNT_ID = "acc-001";
    private static final String AZ = "us-east-1a";
    private static final String REGION = "us-east-1";
    private static final long ZOMBIE_TIMEOUT_MS = 5 * 60 * 1000L; // 5 minutes

    private InMemoryInstanceRepository instanceRepo;
    private ZombieDetector zombieDetector;
    private HealthMonitor healthMonitor;
    private MetricsCollector metricsCollector;

    /** Captures lifecycle events emitted by HealthMonitor/ZombieDetector. */
    private final List<LifecycleEvent> capturedEvents = new ArrayList<>();
    private final LifecycleObserver capturingObserver = capturedEvents::add;

    @BeforeEach
    void setUp() {
        capturedEvents.clear();
        instanceRepo = new InMemoryInstanceRepository();
        metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        zombieDetector = new ZombieDetector(instanceRepo, ZOMBIE_TIMEOUT_MS);
        healthMonitor = new HealthMonitor(zombieDetector, instanceRepo, metricsCollector);
        healthMonitor.addObserver(capturingObserver);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private InstanceAggregate buildRunningInstance(String instanceId, String hostId) {
        InstanceType type = new InstanceType("t3.micro", 2, 1024, "x86_64", "general");
        ENI eni = new ENI("eni-" + instanceId, instanceId, "subnet-1", "vpc-1", AZ,
                "10.0.0.1", null, "02:00:00:00:00:01", List.of(), true, System.currentTimeMillis());
        Volume vol = new Volume("vol-" + instanceId, ACCOUNT_ID, AZ, 8, "gp2", instanceId,
                "/dev/sda1", VolumeState.IN_USE, null, System.currentTimeMillis());
        BlockDeviceMapping bdm = new BlockDeviceMapping("/dev/sda1", "vol-" + instanceId, null, 8, "gp2", true);
        MetadataProfile mp = new MetadataProfile(instanceId, "t3.micro", AZ, REGION,
                "10.0.0.1", null, "02:00:00:00:00:01", List.of("sg-1"), null, null, 1);
        Image image = new Image("ami-1", "test", "test image", "x86_64", 8, "owner-1", System.currentTimeMillis());

        Map<String, String> tags = hostId != null ? Map.of("hostId", hostId) : Map.of();

        InstanceAggregate instance = new InstanceAggregateBuilder()
                .instanceId(InstanceId.of(instanceId))
                .accountId(ACCOUNT_ID)
                .region(REGION)
                .availabilityZone(AZ)
                .compute(new ComputeComponent(type, 2, 1024, "mock"))
                .network(new NetworkComponent(List.of(eni)))
                .storage(new StorageComponent(List.of(bdm), List.of(vol)))
                .context(new ContextComponent(mp, true))
                .instanceType(type)
                .image(image)
                .tags(tags)
                .build();

        instance.setState(InstanceState.RUNNING);
        return instance;
    }

    private ObservedInstanceState healthyState(String instanceId) {
        return new ObservedInstanceState(instanceId, InstanceState.RUNNING, "HEALTHY",
                1L, Map.of(), null, false, System.currentTimeMillis());
    }

    private ObservedInstanceState degradedState(String instanceId) {
        return new ObservedInstanceState(instanceId, InstanceState.RUNNING, "DEGRADED",
                1L, Map.of(), "disk I/O error", false, System.currentTimeMillis());
    }

    // ── 1. Zombie detection after heartbeat timeout ───────────────────────────

    @Test
    void detectZombies_instanceWithNoHeartbeat_isDetectedAsZombie() {
        // Requirement 12.2
        String instanceId = "i-zombie001";
        InstanceAggregate instance = buildRunningInstance(instanceId, "host-1");
        instanceRepo.save(instance);

        // No heartbeat recorded for host-1
        long currentTime = System.currentTimeMillis() + ZOMBIE_TIMEOUT_MS + 1000L;
        List<String> zombies = zombieDetector.detectZombies(currentTime);

        assertTrue(zombies.contains(instanceId),
                "Instance with no heartbeat should be detected as zombie");
    }

    @Test
    void detectZombies_instanceWithRecentHeartbeat_isNotZombie() {
        // Requirement 12.2
        String instanceId = "i-alive001";
        String hostId = "host-alive";
        InstanceAggregate instance = buildRunningInstance(instanceId, hostId);
        instanceRepo.save(instance);

        long now = System.currentTimeMillis();
        zombieDetector.recordHeartbeat(hostId, now);

        List<String> zombies = zombieDetector.detectZombies(now + 1000L); // 1 second later

        assertFalse(zombies.contains(instanceId),
                "Instance with recent heartbeat should not be detected as zombie");
    }

    @Test
    void detectZombies_heartbeatExpiredBeyondTimeout_isZombie() {
        // Requirement 12.2
        String instanceId = "i-zombie002";
        String hostId = "host-expired";
        InstanceAggregate instance = buildRunningInstance(instanceId, hostId);
        instanceRepo.save(instance);

        long heartbeatTime = 1_000_000L;
        zombieDetector.recordHeartbeat(hostId, heartbeatTime);

        // Advance time beyond timeout
        long currentTime = heartbeatTime + ZOMBIE_TIMEOUT_MS + 1L;
        List<String> zombies = zombieDetector.detectZombies(currentTime);

        assertTrue(zombies.contains(instanceId),
                "Instance whose heartbeat expired beyond timeout should be zombie");
    }

    @Test
    void detectZombies_heartbeatExactlyAtTimeout_isNotZombie() {
        // Boundary: exactly at timeout is NOT zombie (> not >=)
        String instanceId = "i-boundary001";
        String hostId = "host-boundary";
        InstanceAggregate instance = buildRunningInstance(instanceId, hostId);
        instanceRepo.save(instance);

        long heartbeatTime = 1_000_000L;
        zombieDetector.recordHeartbeat(hostId, heartbeatTime);

        long currentTime = heartbeatTime + ZOMBIE_TIMEOUT_MS; // exactly at timeout
        List<String> zombies = zombieDetector.detectZombies(currentTime);

        assertFalse(zombies.contains(instanceId),
                "Instance at exactly the timeout boundary should not be zombie");
    }

    // ── 2. ZombieDetected event emission ─────────────────────────────────────

    @Test
    void detectZombies_emitsZombieDetectedEvent() {
        // Requirement 12.3
        String instanceId = "i-zombie003";
        InstanceAggregate instance = buildRunningInstance(instanceId, "host-2");
        instanceRepo.save(instance);

        long currentTime = System.currentTimeMillis() + ZOMBIE_TIMEOUT_MS + 1000L;
        zombieDetector.detectZombies(currentTime);

        assertFalse(capturedEvents.isEmpty(), "ZombieDetected event should be emitted");
        LifecycleEvent event = capturedEvents.get(0);
        assertEquals(instanceId, event.instanceId());
        assertEquals(ZombieDetector.ZOMBIE_REASON, event.reason());
        assertEquals(InstanceState.RUNNING, event.previousState());
        assertEquals(InstanceState.RUNNING, event.newState());
    }

    @Test
    void runHealthCheck_emitsZombieDetectedEventViaHealthMonitor() {
        // Requirement 12.3 — via HealthMonitor
        String instanceId = "i-zombie004";
        InstanceAggregate instance = buildRunningInstance(instanceId, "host-3");
        instanceRepo.save(instance);

        long currentTime = System.currentTimeMillis() + ZOMBIE_TIMEOUT_MS + 1000L;
        List<String> zombies = healthMonitor.runHealthCheck(Map.of(), currentTime);

        assertTrue(zombies.contains(instanceId));
        long zombieEvents = capturedEvents.stream()
                .filter(e -> ZombieDetector.ZOMBIE_REASON.equals(e.reason()))
                .count();
        // ZombieDetector emits once, HealthMonitor emits again — at least 1 total
        assertTrue(zombieEvents >= 1, "At least one ZombieDetected event should be emitted");
    }

    // ── 3. Non-RUNNING instances are not checked for zombies ─────────────────

    @Test
    void detectZombies_stoppedInstance_isIgnored() {
        String instanceId = "i-stopped001";
        InstanceAggregate instance = buildRunningInstance(instanceId, "host-stopped");
        instance.setState(InstanceState.STOPPED);
        instanceRepo.save(instance);

        long currentTime = System.currentTimeMillis() + ZOMBIE_TIMEOUT_MS + 1000L;
        List<String> zombies = zombieDetector.detectZombies(currentTime);

        assertFalse(zombies.contains(instanceId),
                "Stopped instances should not be checked for zombie status");
    }

    // ── 4. Reconciliation when HostAgent reconnects ───────────────────────────

    @Test
    void onHostReconnected_updatesHeartbeatAndPreventsZombieDetection() {
        // Requirement 12.6
        String instanceId = "i-reconnect001";
        String hostId = "host-reconnect";
        InstanceAggregate instance = buildRunningInstance(instanceId, hostId);
        instanceRepo.save(instance);

        // Host was silent — would be zombie
        long silentTime = 1_000_000L;
        long reconnectTime = silentTime + ZOMBIE_TIMEOUT_MS + 5000L;

        // Host reconnects
        healthMonitor.onHostReconnected(hostId, reconnectTime, Map.of(
                instanceId, healthyState(instanceId)
        ));

        // Now check zombies at reconnect time — should not be zombie anymore
        List<String> zombies = zombieDetector.detectZombies(reconnectTime + 1000L);
        assertFalse(zombies.contains(instanceId),
                "Instance should not be zombie after host reconnects");
    }

    @Test
    void onHostReconnected_resetsDegradedCounterForHealthyInstances() {
        // Requirement 12.6
        String instanceId = "i-reconnect002";
        String hostId = "host-reconnect2";
        InstanceAggregate instance = buildRunningInstance(instanceId, hostId);
        instanceRepo.save(instance);

        long now = System.currentTimeMillis();
        zombieDetector.recordHeartbeat(hostId, now);

        // Simulate 2 degraded checks (below threshold of 3)
        healthMonitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now);
        healthMonitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now + 1000L);

        // Host reconnects with healthy state — counter should reset
        healthMonitor.onHostReconnected(hostId, now + 2000L, Map.of(
                instanceId, healthyState(instanceId)
        ));

        // Next degraded check should not immediately trigger HealthDegraded (counter was reset)
        capturedEvents.clear();
        healthMonitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now + 3000L);

        long healthDegradedEvents = capturedEvents.stream()
                .filter(e -> HealthMonitor.HEALTH_DEGRADED_REASON.equals(e.reason()))
                .count();
        assertEquals(0, healthDegradedEvents,
                "After reconnect reset, a single degraded check should not trigger HealthDegraded");
    }

    // ── 5. InstanceHealthDegraded after N consecutive degraded checks ─────────

    @Test
    void evaluateInstanceHealth_nConsecutiveDegradedChecks_emitsHealthDegradedEvent() {
        // Requirement 12.5
        int threshold = 3;
        HealthMonitor monitor = new HealthMonitor(zombieDetector, instanceRepo, metricsCollector, threshold);
        monitor.addObserver(capturingObserver);

        String instanceId = "i-degraded001";
        InstanceAggregate instance = buildRunningInstance(instanceId, "host-deg");
        instanceRepo.save(instance);

        long now = System.currentTimeMillis();
        zombieDetector.recordHeartbeat("host-deg", now);

        // N-1 degraded checks — no event yet
        for (int i = 0; i < threshold - 1; i++) {
            monitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now + i * 1000L);
        }
        long eventsBefore = capturedEvents.stream()
                .filter(e -> HealthMonitor.HEALTH_DEGRADED_REASON.equals(e.reason()))
                .count();
        assertEquals(0, eventsBefore, "No HealthDegraded event before reaching threshold");

        // Nth degraded check — event should fire
        monitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now + threshold * 1000L);
        long eventsAfter = capturedEvents.stream()
                .filter(e -> HealthMonitor.HEALTH_DEGRADED_REASON.equals(e.reason()))
                .count();
        assertEquals(1, eventsAfter, "HealthDegraded event should fire on Nth consecutive degraded check");
    }

    @Test
    void evaluateInstanceHealth_healthyCheckResetsCounter() {
        // Requirement 12.5 — counter resets on healthy check
        int threshold = 3;
        HealthMonitor monitor = new HealthMonitor(zombieDetector, instanceRepo, metricsCollector, threshold);
        monitor.addObserver(capturingObserver);

        String instanceId = "i-degraded002";
        InstanceAggregate instance = buildRunningInstance(instanceId, "host-deg2");
        instanceRepo.save(instance);

        long now = System.currentTimeMillis();
        zombieDetector.recordHeartbeat("host-deg2", now);

        // 2 degraded checks
        monitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now);
        monitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now + 1000L);

        // 1 healthy check — resets counter
        monitor.evaluateInstanceHealth(instanceId, healthyState(instanceId), now + 2000L);

        // 2 more degraded checks — should not trigger event (counter was reset)
        monitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now + 3000L);
        monitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now + 4000L);

        long healthDegradedEvents = capturedEvents.stream()
                .filter(e -> HealthMonitor.HEALTH_DEGRADED_REASON.equals(e.reason()))
                .count();
        assertEquals(0, healthDegradedEvents,
                "Healthy check should reset counter; subsequent degraded checks should not trigger event");
    }

    @Test
    void evaluateInstanceHealth_nullObservedState_countedAsDegraded() {
        // Requirement 12.4 — null ObservedInstanceState (no report from agent) is degraded
        int threshold = 2;
        HealthMonitor monitor = new HealthMonitor(zombieDetector, instanceRepo, metricsCollector, threshold);
        monitor.addObserver(capturingObserver);

        String instanceId = "i-degraded003";
        InstanceAggregate instance = buildRunningInstance(instanceId, "host-deg3");
        instanceRepo.save(instance);

        long now = System.currentTimeMillis();
        zombieDetector.recordHeartbeat("host-deg3", now);

        monitor.evaluateInstanceHealth(instanceId, null, now);
        monitor.evaluateInstanceHealth(instanceId, null, now + 1000L);

        long healthDegradedEvents = capturedEvents.stream()
                .filter(e -> HealthMonitor.HEALTH_DEGRADED_REASON.equals(e.reason()))
                .count();
        assertEquals(1, healthDegradedEvents,
                "Null ObservedInstanceState should count as degraded");
    }

    @Test
    void evaluateInstanceHealth_healthDegradedEventContainsCorrectInstanceId() {
        int threshold = 1;
        HealthMonitor monitor = new HealthMonitor(zombieDetector, instanceRepo, metricsCollector, threshold);
        monitor.addObserver(capturingObserver);

        String instanceId = "i-degraded004";
        InstanceAggregate instance = buildRunningInstance(instanceId, "host-deg4");
        instanceRepo.save(instance);

        long now = System.currentTimeMillis();
        zombieDetector.recordHeartbeat("host-deg4", now);

        monitor.evaluateInstanceHealth(instanceId, degradedState(instanceId), now);

        LifecycleEvent event = capturedEvents.stream()
                .filter(e -> HealthMonitor.HEALTH_DEGRADED_REASON.equals(e.reason()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No HealthDegraded event emitted"));

        assertEquals(instanceId, event.instanceId());
        assertEquals(InstanceState.RUNNING, event.previousState());
        assertEquals(InstanceState.RUNNING, event.newState());
    }

    // ── 6. Zombie metrics ─────────────────────────────────────────────────────

    @Test
    void zombieMetrics_trackCountAndAverageDetectionTime() {
        // Requirement 12.7
        String instanceId1 = "i-metrics001";
        String instanceId2 = "i-metrics002";
        InstanceAggregate inst1 = buildRunningInstance(instanceId1, "host-m1");
        InstanceAggregate inst2 = buildRunningInstance(instanceId2, "host-m2");
        instanceRepo.save(inst1);
        instanceRepo.save(inst2);

        long heartbeatTime = 1_000_000L;
        zombieDetector.recordHeartbeat("host-m1", heartbeatTime);
        zombieDetector.recordHeartbeat("host-m2", heartbeatTime);

        long currentTime = heartbeatTime + ZOMBIE_TIMEOUT_MS + 10_000L;
        zombieDetector.detectZombies(currentTime);

        assertEquals(2, healthMonitor.getZombieCount(),
                "Zombie count should reflect number of detected zombies");
        assertTrue(healthMonitor.getAverageDetectionTimeMs() > 0,
                "Average detection time should be positive after detecting zombies");
    }

    @Test
    void zombieMetrics_noZombiesDetected_averageIsZero() {
        // Requirement 12.7
        assertEquals(0, healthMonitor.getZombieCount());
        assertEquals(0, healthMonitor.getAverageDetectionTimeMs());
    }

    // ── 7. Multiple instances tracked independently ───────────────────────────

    @Test
    void multipleInstances_zombieDetectionIsIndependent() {
        String aliveId = "i-alive002";
        String zombieId = "i-zombie005";
        String aliveHost = "host-alive2";
        String zombieHost = "host-zombie2";

        InstanceAggregate alive = buildRunningInstance(aliveId, aliveHost);
        InstanceAggregate zombie = buildRunningInstance(zombieId, zombieHost);
        instanceRepo.save(alive);
        instanceRepo.save(zombie);

        long now = 2_000_000L;
        long currentTime = now + ZOMBIE_TIMEOUT_MS + 1000L;
        zombieDetector.recordHeartbeat(aliveHost, currentTime); // alive host has recent heartbeat

        // zombie host has no heartbeat
        List<String> zombies = zombieDetector.detectZombies(currentTime);

        assertTrue(zombies.contains(zombieId), "Instance with expired heartbeat should be zombie");
        assertFalse(zombies.contains(aliveId), "Instance with recent heartbeat should not be zombie");
    }

    // ── 8. recordHeartbeat via HealthMonitor ──────────────────────────────────

    @Test
    void recordHeartbeat_viaHealthMonitor_preventsZombieDetection() {
        // Requirement 12.1
        String instanceId = "i-hb001";
        String hostId = "host-hb";
        InstanceAggregate instance = buildRunningInstance(instanceId, hostId);
        instanceRepo.save(instance);

        long now = System.currentTimeMillis();
        healthMonitor.recordHeartbeat(hostId, now);

        List<String> zombies = zombieDetector.detectZombies(now + 1000L);
        assertFalse(zombies.contains(instanceId),
                "Heartbeat recorded via HealthMonitor should prevent zombie detection");
    }
}
