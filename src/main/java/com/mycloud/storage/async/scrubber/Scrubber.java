package com.mycloud.storage.async.scrubber;

import com.mycloud.observability.MetricsCollector;
import com.mycloud.storage.dataplane.MockStorageNodeAdapter;
import com.mycloud.storage.dataplane.StorageNodeAdapter;
import com.mycloud.storage.dataplane.StorageNodeManager;
import com.mycloud.storage.dataplane.StorageNodeInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Performs bounded integrity scans over the mock dataplane and repairs corrupted payloads when possible.
 */
public final class Scrubber {

    private final StorageNodeManager storageNodeManager;
    private final MetricsCollector metricsCollector;
    private final int maxVerificationsPerRun;
    private final ConcurrentHashMap<String, Long> lastVerifiedAt = new ConcurrentHashMap<>();
    private final Set<String> degradedPayloads = java.util.Collections.synchronizedSet(new LinkedHashSet<>());
    private final CopyOnWriteArrayList<String> alerts = new CopyOnWriteArrayList<>();

    public Scrubber(StorageNodeManager storageNodeManager,
                    MetricsCollector metricsCollector) {
        this(storageNodeManager, metricsCollector, 64);
    }

    public Scrubber(StorageNodeManager storageNodeManager,
                    MetricsCollector metricsCollector,
                    int maxVerificationsPerRun) {
        this.storageNodeManager = Objects.requireNonNull(storageNodeManager, "storageNodeManager must not be null");
        this.metricsCollector = metricsCollector;
        this.maxVerificationsPerRun = Math.max(1, maxVerificationsPerRun);
    }

    public void runFullScan() {
        List<PayloadLocation> payloads = collectPayloadLocations();
        payloads.stream()
                .sorted(Comparator.comparingLong(location -> lastVerifiedAt.getOrDefault(location.manifestId(), 0L)))
                .limit(maxVerificationsPerRun)
                .forEach(location -> verifyChunkIntegrity(location.manifestId(), location.nodeId(), location.availabilityZone()));
    }

    public boolean verifyChunkIntegrity(String manifestId) {
        for (PayloadLocation location : collectPayloadLocations()) {
            if (location.manifestId().equals(manifestId)) {
                return verifyChunkIntegrity(location.manifestId(), location.nodeId(), location.availabilityZone());
            }
        }
        return false;
    }

    public boolean repairCorruptedChunk(String manifestId) {
        for (PayloadLocation location : collectPayloadLocations()) {
            if (location.manifestId().equals(manifestId)) {
                StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(location.nodeId(), location.availabilityZone());
                if (adapter instanceof MockStorageNodeAdapter mock && mock.repairPayload(manifestId)) {
                    degradedPayloads.remove(manifestId);
                    return true;
                }
                return false;
            }
        }
        return false;
    }

    public List<String> degradedPayloads() {
        synchronized (degradedPayloads) {
            return List.copyOf(degradedPayloads);
        }
    }

    public List<String> alerts() {
        return List.copyOf(alerts);
    }

    private boolean verifyChunkIntegrity(String manifestId, String nodeId, String availabilityZone) {
        StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(nodeId, availabilityZone);
        lastVerifiedAt.put(manifestId, System.currentTimeMillis());
        boolean healthy = adapter.verifyIntegrity(manifestId);
        if (healthy) {
            degradedPayloads.remove(manifestId);
            if (metricsCollector != null) {
                metricsCollector.recordRequest("storage.scrubber.verify");
            }
            return true;
        }

        if (repairCorruptedChunk(manifestId)) {
            if (metricsCollector != null) {
                metricsCollector.recordRequest("storage.scrubber.repair");
            }
            return true;
        }

        degradedPayloads.add(manifestId);
        alerts.add("Critical: unable to repair payload " + manifestId);
        if (metricsCollector != null) {
            metricsCollector.recordError("storage.scrubber", 500);
        }
        return false;
    }

    private List<PayloadLocation> collectPayloadLocations() {
        List<PayloadLocation> payloads = new ArrayList<>();
        for (StorageNodeInfo nodeInfo : storageNodeManager.getNodes().values()) {
            StorageNodeAdapter adapter = storageNodeManager.getAdapter(nodeInfo.nodeId());
            if (adapter instanceof MockStorageNodeAdapter mock) {
                for (String manifestId : mock.manifestIds()) {
                    payloads.add(new PayloadLocation(nodeInfo.nodeId(), nodeInfo.availabilityZone(), manifestId));
                }
            }
        }
        return payloads;
    }

    private record PayloadLocation(String nodeId, String availabilityZone, String manifestId) {}
}
