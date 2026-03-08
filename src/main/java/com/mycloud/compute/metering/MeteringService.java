package com.mycloud.compute.metering;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;
import com.mycloud.compute.lifecycle.LifecycleObserver;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.compute.repository.UsageRecordRepository;
import com.mycloud.observability.MetricsCollector;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Measures resource consumption by observing instance lifecycle transitions.
 * Implements the Observer (GoF) pattern via {@link LifecycleObserver}.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>Start usage tracking when an instance transitions to RUNNING.</li>
 *   <li>Emit an immutable {@link UsageRecord} when the instance leaves RUNNING.</li>
 *   <li>Enforce a minimum billing duration of 60 seconds.</li>
 *   <li>Produce records for instance seconds, attached volumes, and public IP time.</li>
 *   <li>Generate retroactive records to cover any measurement gaps.</li>
 * </ul>
 *
 * Requirements: 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.10, 14.4
 */
public class MeteringService implements LifecycleObserver {

    /** Minimum billable duration in seconds (Requirement 9.1). */
    static final long MIN_BILLING_SECONDS = 60L;

    private static final String SERVICE_NAME = "metering-service";

    /** Tracks the timestamp (ms) when each instance entered RUNNING. */
    private final ConcurrentHashMap<String, Long> runningStartTimes = new ConcurrentHashMap<>();

    private final UsageRecordRepository usageRecordRepository;
    private final InstanceRepository instanceRepository;
    private final MetricsCollector metricsCollector;

    public MeteringService(UsageRecordRepository usageRecordRepository,
                           InstanceRepository instanceRepository,
                           MetricsCollector metricsCollector) {
        this.usageRecordRepository = usageRecordRepository;
        this.instanceRepository = instanceRepository;
        this.metricsCollector = metricsCollector;
    }

    /**
     * Receives lifecycle transition events from the {@link com.mycloud.compute.lifecycle.InstanceStateMachine}.
     * Starts or stops usage tracking based on the transition direction.
     */
    @Override
    public void onLifecycleEvent(LifecycleEvent event) {
        if (event.newState() == InstanceState.RUNNING) {
            handleEnteredRunning(event);
        } else if (event.previousState() == InstanceState.RUNNING) {
            handleExitedRunning(event);
        }
    }

    /**
     * Records the start time when an instance enters RUNNING.
     * Requirement 9.1
     */
    private void handleEnteredRunning(LifecycleEvent event) {
        runningStartTimes.put(event.instanceId(), event.timestamp());
        metricsCollector.recordRequest(SERVICE_NAME);
    }

    /**
     * Emits UsageRecords for all resource types when an instance leaves RUNNING.
     * Enforces the minimum 60-second billing window.
     * Requirements: 9.2, 9.3
     */
    private void handleExitedRunning(LifecycleEvent event) {
        Long startMs = runningStartTimes.remove(event.instanceId());
        if (startMs == null) {
            // No tracked start — generate a retroactive record (Requirement 9.10)
            generateRetroactiveRecord(event);
            return;
        }

        long endMs = event.timestamp();
        emitUsageRecords(event.instanceId(), startMs, endMs);
    }

    /**
     * Emits all applicable UsageRecords for the given instance and time window.
     * Covers: instance seconds, volume seconds, public IP seconds.
     * Requirements: 9.3, 9.5
     */
    private void emitUsageRecords(String instanceId, long startMs, long endMs) {
        long rawSeconds = (endMs - startMs) / 1000L;
        long billedSeconds = Math.max(rawSeconds, MIN_BILLING_SECONDS);

        Optional<InstanceAggregate> instanceOpt = instanceRepository.findById(InstanceId.of(instanceId));

        String accountId = instanceOpt.map(InstanceAggregate::getAccountId).orElse("unknown");

        // Instance running seconds
        usageRecordRepository.append(new UsageRecord(
                UUID.randomUUID().toString(),
                instanceId,
                UsageType.INSTANCE_RUNNING,
                accountId,
                startMs,
                endMs,
                billedSeconds,
                "seconds",
                Map.of("billingAdjusted", String.valueOf(rawSeconds < MIN_BILLING_SECONDS))
        ));

        metricsCollector.recordRequest(SERVICE_NAME);

        if (instanceOpt.isEmpty()) {
            return;
        }

        InstanceAggregate instance = instanceOpt.get();

        // Volume attached seconds (one record per attached volume)
        List<com.mycloud.compute.storage.Volume> volumes = instance.getStorage().getVolumes();
        for (com.mycloud.compute.storage.Volume volume : volumes) {
            usageRecordRepository.append(new UsageRecord(
                    UUID.randomUUID().toString(),
                    instanceId,
                    UsageType.VOLUME_ATTACHED,
                    accountId,
                    startMs,
                    endMs,
                    billedSeconds,
                    "seconds",
                    Map.of("volumeId", volume.volumeId(), "sizeGB", String.valueOf(volume.sizeGB()))
            ));
        }

        // Public IP seconds (if a public IP was allocated)
        String publicIp = instance.getNetwork().getPrimaryEni().publicIpAddress();
        if (publicIp != null && !publicIp.isBlank()) {
            usageRecordRepository.append(new UsageRecord(
                    UUID.randomUUID().toString(),
                    instanceId,
                    UsageType.PUBLIC_IP_ALLOCATED,
                    accountId,
                    startMs,
                    endMs,
                    billedSeconds,
                    "seconds",
                    Map.of("publicIp", publicIp)
            ));
        }
    }

    /**
     * Generates a retroactive UsageRecord when a gap in measurement is detected.
     * Uses the event timestamp as both start and end, applying the minimum billing window.
     * Requirement 9.10
     */
    private void generateRetroactiveRecord(LifecycleEvent event) {
        long endMs = event.timestamp();
        long startMs = endMs - (MIN_BILLING_SECONDS * 1000L);

        Optional<InstanceAggregate> instanceOpt = instanceRepository.findById(InstanceId.of(event.instanceId()));
        String accountId = instanceOpt.map(InstanceAggregate::getAccountId).orElse("unknown");

        usageRecordRepository.append(new UsageRecord(
                UUID.randomUUID().toString(),
                event.instanceId(),
                UsageType.INSTANCE_RUNNING,
                accountId,
                startMs,
                endMs,
                MIN_BILLING_SECONDS,
                "seconds",
                Map.of("retroactive", "true")
        ));

        metricsCollector.recordRequest(SERVICE_NAME);
    }

    /**
     * Detects and fills measurement gaps for all currently tracked running instances.
     * Should be called periodically or on system recovery.
     * Requirement 9.10
     */
    public void reconcileGaps(long currentTimeMs) {
        for (Map.Entry<String, Long> entry : runningStartTimes.entrySet()) {
            String instanceId = entry.getKey();
            long startMs = entry.getValue();

            List<UsageRecord> existing = usageRecordRepository.findByInstanceId(instanceId);
            long lastRecordedEnd = existing.stream()
                    .mapToLong(UsageRecord::endTimestamp)
                    .max()
                    .orElse(startMs);

            if (currentTimeMs - lastRecordedEnd > MIN_BILLING_SECONDS * 1000L) {
                Optional<InstanceAggregate> instanceOpt = instanceRepository.findById(InstanceId.of(instanceId));
                String accountId = instanceOpt.map(InstanceAggregate::getAccountId).orElse("unknown");

                usageRecordRepository.append(new UsageRecord(
                        UUID.randomUUID().toString(),
                        instanceId,
                        UsageType.INSTANCE_RUNNING,
                        accountId,
                        lastRecordedEnd,
                        currentTimeMs,
                        (currentTimeMs - lastRecordedEnd) / 1000L,
                        "seconds",
                        Map.of("retroactive", "true", "reason", "gap-reconciliation")
                ));
            }
        }
    }
}
