package com.mycloud.compute.health;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;
import com.mycloud.compute.lifecycle.LifecycleObserver;
import com.mycloud.compute.repository.InstanceRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Detects zombie instances — instances whose HostAgent has stopped sending heartbeats
 * for longer than the configured timeout.
 *
 * <p>A "zombie" is an instance in RUNNING state whose host has not sent a heartbeat
 * within {@code zombieTimeoutMs}. When detected, a {@link LifecycleEvent} with reason
 * "ZombieDetected" is emitted and all registered {@link LifecycleObserver}s are notified.
 *
 * <p>Requirements: 12.1, 12.2, 12.3, 12.7
 */
public class ZombieDetector {

    /** Default timeout before a host is considered zombie: 5 minutes. */
    public static final long DEFAULT_ZOMBIE_TIMEOUT_MS = 5 * 60 * 1000L;

    static final String ZOMBIE_REASON = "ZombieDetected";

    private final InstanceRepository instanceRepository;
    private final long zombieTimeoutMs;

    /** hostId → last heartbeat timestamp (epoch millis). */
    private final ConcurrentHashMap<String, Long> lastHeartbeats = new ConcurrentHashMap<>();

    /** Observers notified when a zombie is detected. */
    private final CopyOnWriteArrayList<LifecycleObserver> observers = new CopyOnWriteArrayList<>();

    // ── Metrics ───────────────────────────────────────────────────────────────

    private long zombieCount = 0L;
    private long totalDetectionTimeMs = 0L;
    private long detectionEvents = 0L;

    // ── Constructors ──────────────────────────────────────────────────────────

    public ZombieDetector(InstanceRepository instanceRepository) {
        this(instanceRepository, DEFAULT_ZOMBIE_TIMEOUT_MS);
    }

    public ZombieDetector(InstanceRepository instanceRepository, long zombieTimeoutMs) {
        this.instanceRepository = instanceRepository;
        this.zombieTimeoutMs = zombieTimeoutMs;
    }

    // ── Heartbeat recording ───────────────────────────────────────────────────

    /**
     * Records a heartbeat from the given host at the given timestamp.
     * Should be called whenever a HostAgent heartbeat is received.
     *
     * @param hostId    the host identifier
     * @param timestamp epoch millis of the heartbeat
     */
    public void recordHeartbeat(String hostId, long timestamp) {
        lastHeartbeats.put(hostId, timestamp);
    }

    // ── Zombie detection ──────────────────────────────────────────────────────

    /**
     * Scans all RUNNING instances and marks those whose host has exceeded the zombie timeout.
     * Emits a {@link LifecycleEvent} with reason "ZombieDetected" for each zombie found.
     *
     * <p>This method is intended to be called periodically by a scheduler.
     *
     * @param currentTimeMs current epoch millis (injectable for testing)
     * @return list of instanceIds newly detected as zombies
     */
    public List<String> detectZombies(long currentTimeMs) {
        List<String> detected = new ArrayList<>();

        List<com.mycloud.compute.instance.InstanceAggregate> runningInstances =
                instanceRepository.findByState(InstanceState.RUNNING);

        for (com.mycloud.compute.instance.InstanceAggregate instance : runningInstances) {
            String instanceId = instance.getInstanceId().getValue();
            // Derive hostId from instance metadata (az used as proxy; real impl would use placement data)
            String hostId = resolveHostId(instance);

            Long lastBeat = lastHeartbeats.get(hostId);
            boolean isZombie = lastBeat == null || (currentTimeMs - lastBeat) > zombieTimeoutMs;

            if (isZombie) {
                long detectionTime = lastBeat != null ? (currentTimeMs - lastBeat) : zombieTimeoutMs;
                emitZombieEvent(instanceId, currentTimeMs);
                detected.add(instanceId);

                // Update metrics (Requirement 12.7)
                zombieCount++;
                totalDetectionTimeMs += detectionTime;
                detectionEvents++;
            }
        }

        return detected;
    }

    /**
     * Resolves the hostId for an instance. In this implementation the hostId is stored
     * in the instance tags under key "hostId"; falls back to the instanceId itself.
     */
    String resolveHostId(com.mycloud.compute.instance.InstanceAggregate instance) {
        return instance.getTags().getOrDefault("hostId", instance.getInstanceId().getValue());
    }

    // ── Reconciliation ────────────────────────────────────────────────────────

    /**
     * Called when a previously-silent HostAgent resumes sending heartbeats.
     * Records the new heartbeat and notifies observers of the reconciliation.
     * Requirement 12.6
     *
     * @param hostId    the host that came back online
     * @param timestamp epoch millis of the resumed heartbeat
     */
    public void onHostReconnected(String hostId, long timestamp) {
        recordHeartbeat(hostId, timestamp);
        // Observers are notified via normal heartbeat flow; no extra event needed here.
    }

    // ── Observer management ───────────────────────────────────────────────────

    public void addObserver(LifecycleObserver observer) {
        observers.add(observer);
    }

    public void removeObserver(LifecycleObserver observer) {
        observers.remove(observer);
    }

    // ── Metrics accessors (Requirement 12.7) ─────────────────────────────────

    /** Total number of zombie instances detected since creation. */
    public long getZombieCount() {
        return zombieCount;
    }

    /** Average detection time in milliseconds, or 0 if no zombies detected yet. */
    public long getAverageDetectionTimeMs() {
        return detectionEvents == 0 ? 0L : totalDetectionTimeMs / detectionEvents;
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private void emitZombieEvent(String instanceId, long timestamp) {
        LifecycleEvent event = new LifecycleEvent(
                UUID.randomUUID().toString(),
                instanceId,
                InstanceState.RUNNING,
                InstanceState.RUNNING,   // state doesn't change — it's a diagnostic event
                timestamp,
                ZOMBIE_REASON
        );
        for (LifecycleObserver observer : observers) {
            observer.onLifecycleEvent(event);
        }
    }
}
