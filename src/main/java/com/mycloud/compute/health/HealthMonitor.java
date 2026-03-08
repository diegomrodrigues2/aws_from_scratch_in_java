package com.mycloud.compute.health;

import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;
import com.mycloud.compute.lifecycle.LifecycleObserver;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.observability.MetricsCollector;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Monitors the health of running instances by tracking HostAgent heartbeats and
 * ObservedInstanceState reports. Delegates zombie detection to {@link ZombieDetector}.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>Record heartbeats from HostAgents (Requirement 12.1).</li>
 *   <li>Detect zombie instances via ZombieDetector (Requirement 12.2, 12.3).</li>
 *   <li>Track consecutive degraded health checks per instance (Requirement 12.4, 12.5).</li>
 *   <li>Emit InstanceHealthDegraded events after N consecutive degraded checks (Requirement 12.5).</li>
 *   <li>Reconcile state when a HostAgent reconnects (Requirement 12.6).</li>
 *   <li>Expose zombie metrics (Requirement 12.7).</li>
 * </ul>
 *
 * Requirements: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7
 */
public class HealthMonitor {

    static final String HEALTH_DEGRADED_REASON = "InstanceHealthDegraded";
    static final String SERVICE_NAME = "health-monitor";

    /** Default number of consecutive degraded checks before emitting HealthDegraded event. */
    public static final int DEFAULT_DEGRADED_THRESHOLD = 3;

    private final ZombieDetector zombieDetector;
    private final InstanceRepository instanceRepository;
    private final MetricsCollector metricsCollector;
    private final int degradedThreshold;

    /** instanceId → count of consecutive degraded health checks. */
    private final ConcurrentHashMap<String, Integer> degradedCheckCounts = new ConcurrentHashMap<>();

    /** Observers notified on health events (zombie, degraded). */
    private final CopyOnWriteArrayList<LifecycleObserver> observers = new CopyOnWriteArrayList<>();

    // ── Constructors ──────────────────────────────────────────────────────────

    public HealthMonitor(ZombieDetector zombieDetector,
                         InstanceRepository instanceRepository,
                         MetricsCollector metricsCollector) {
        this(zombieDetector, instanceRepository, metricsCollector, DEFAULT_DEGRADED_THRESHOLD);
    }

    public HealthMonitor(ZombieDetector zombieDetector,
                         InstanceRepository instanceRepository,
                         MetricsCollector metricsCollector,
                         int degradedThreshold) {
        this.zombieDetector = zombieDetector;
        this.instanceRepository = instanceRepository;
        this.metricsCollector = metricsCollector;
        this.degradedThreshold = degradedThreshold;
    }

    // ── Heartbeat handling ────────────────────────────────────────────────────

    /**
     * Records a heartbeat from a HostAgent.
     * Requirement 12.1
     *
     * @param hostId    the host identifier
     * @param timestamp epoch millis of the heartbeat
     */
    public void recordHeartbeat(String hostId, long timestamp) {
        zombieDetector.recordHeartbeat(hostId, timestamp);
        metricsCollector.recordRequest(SERVICE_NAME);
    }

    // ── Periodic health check ─────────────────────────────────────────────────

    /**
     * Runs a full health check cycle:
     * <ol>
     *   <li>Detects zombie instances via ZombieDetector.</li>
     *   <li>Evaluates health of each RUNNING instance from its ObservedInstanceState.</li>
     * </ol>
     *
     * <p>Intended to be called periodically by a scheduler.
     *
     * @param observedStates map of instanceId → latest ObservedInstanceState from HostAgents
     * @param currentTimeMs  current epoch millis (injectable for testing)
     * @return list of instanceIds for which a health event was emitted
     */
    public List<String> runHealthCheck(Map<String, ObservedInstanceState> observedStates,
                                       long currentTimeMs) {
        // 1. Zombie detection (Requirement 12.2)
        List<String> zombies = zombieDetector.detectZombies(currentTimeMs);
        for (String zombieId : zombies) {
            notifyObservers(new LifecycleEvent(
                    UUID.randomUUID().toString(),
                    zombieId,
                    InstanceState.RUNNING,
                    InstanceState.RUNNING,
                    currentTimeMs,
                    ZombieDetector.ZOMBIE_REASON
            ));
            metricsCollector.recordError(SERVICE_NAME, 503);
        }

        // 2. Degraded health check (Requirement 12.4, 12.5)
        List<com.mycloud.compute.instance.InstanceAggregate> runningInstances =
                instanceRepository.findByState(InstanceState.RUNNING);

        for (com.mycloud.compute.instance.InstanceAggregate instance : runningInstances) {
            String instanceId = instance.getInstanceId().getValue();
            ObservedInstanceState observed = observedStates.get(instanceId);
            evaluateInstanceHealth(instanceId, observed, currentTimeMs);
        }

        metricsCollector.recordRequest(SERVICE_NAME);
        return zombies;
    }

    /**
     * Evaluates the health of a single instance based on its ObservedInstanceState.
     * Increments the degraded counter if health is not HEALTHY; resets it otherwise.
     * Emits InstanceHealthDegraded after N consecutive degraded checks.
     * Requirement 12.5
     */
    void evaluateInstanceHealth(String instanceId,
                                ObservedInstanceState observed,
                                long currentTimeMs) {
        boolean isDegraded = observed == null
                || !"HEALTHY".equalsIgnoreCase(observed.health())
                || observed.error() != null;

        if (isDegraded) {
            int count = degradedCheckCounts.merge(instanceId, 1, Integer::sum);
            if (count >= degradedThreshold) {
                emitHealthDegradedEvent(instanceId, currentTimeMs);
                // Reset counter so we don't spam events on every subsequent check
                degradedCheckCounts.put(instanceId, 0);
            }
        } else {
            // Reset counter on healthy check
            degradedCheckCounts.remove(instanceId);
        }
    }

    // ── Reconciliation ────────────────────────────────────────────────────────

    /**
     * Called when a HostAgent that was previously silent resumes sending heartbeats.
     * Reconciles the observed state of all instances on that host.
     * Requirement 12.6
     *
     * @param hostId         the host that reconnected
     * @param timestamp      epoch millis of the reconnection heartbeat
     * @param observedStates latest ObservedInstanceState reports from the reconnected host
     */
    public void onHostReconnected(String hostId,
                                  long timestamp,
                                  Map<String, ObservedInstanceState> observedStates) {
        zombieDetector.onHostReconnected(hostId, timestamp);

        // Reset degraded counters for instances on the reconnected host
        for (String instanceId : observedStates.keySet()) {
            ObservedInstanceState state = observedStates.get(instanceId);
            if (state != null && "HEALTHY".equalsIgnoreCase(state.health())) {
                degradedCheckCounts.remove(instanceId);
            }
        }

        metricsCollector.recordRequest(SERVICE_NAME);
    }

    // ── Observer management ───────────────────────────────────────────────────

    public void addObserver(LifecycleObserver observer) {
        observers.add(observer);
        zombieDetector.addObserver(observer);
    }

    public void removeObserver(LifecycleObserver observer) {
        observers.remove(observer);
        zombieDetector.removeObserver(observer);
    }

    // ── Metrics delegation (Requirement 12.7) ────────────────────────────────

    public long getZombieCount() {
        return zombieDetector.getZombieCount();
    }

    public long getAverageDetectionTimeMs() {
        return zombieDetector.getAverageDetectionTimeMs();
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private void emitHealthDegradedEvent(String instanceId, long timestamp) {
        LifecycleEvent event = new LifecycleEvent(
                UUID.randomUUID().toString(),
                instanceId,
                InstanceState.RUNNING,
                InstanceState.RUNNING,
                timestamp,
                HEALTH_DEGRADED_REASON
        );
        notifyObservers(event);
    }

    private void notifyObservers(LifecycleEvent event) {
        for (LifecycleObserver observer : observers) {
            observer.onLifecycleEvent(event);
        }
    }
}
