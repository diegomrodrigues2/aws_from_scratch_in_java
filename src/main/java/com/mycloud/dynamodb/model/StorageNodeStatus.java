package com.mycloud.dynamodb.model;

import java.util.Objects;

public class StorageNodeStatus {

    private final String nodeId;
    private final String availabilityZone;
    private final NodeHealth health;
    private final long diskUsageBytes;
    private final long walSizeBytes;
    private final long lastCheckpointLSN;
    private final long uptimeMs;

    public StorageNodeStatus(String nodeId, String availabilityZone, NodeHealth health,
                             long diskUsageBytes, long walSizeBytes,
                             long lastCheckpointLSN, long uptimeMs) {
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId must not be null");
        this.availabilityZone = Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        this.health = Objects.requireNonNull(health, "health must not be null");
        this.diskUsageBytes = diskUsageBytes;
        this.walSizeBytes = walSizeBytes;
        this.lastCheckpointLSN = lastCheckpointLSN;
        this.uptimeMs = uptimeMs;
    }

    public String getNodeId() { return nodeId; }
    public String getAvailabilityZone() { return availabilityZone; }
    public NodeHealth getHealth() { return health; }
    public long getDiskUsageBytes() { return diskUsageBytes; }
    public long getWalSizeBytes() { return walSizeBytes; }
    public long getLastCheckpointLSN() { return lastCheckpointLSN; }
    public long getUptimeMs() { return uptimeMs; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StorageNodeStatus)) return false;
        StorageNodeStatus that = (StorageNodeStatus) o;
        return diskUsageBytes == that.diskUsageBytes && walSizeBytes == that.walSizeBytes
                && lastCheckpointLSN == that.lastCheckpointLSN && uptimeMs == that.uptimeMs
                && Objects.equals(nodeId, that.nodeId)
                && Objects.equals(availabilityZone, that.availabilityZone)
                && health == that.health;
    }

    @Override
    public int hashCode() {
        return Objects.hash(nodeId, availabilityZone, health, diskUsageBytes,
                walSizeBytes, lastCheckpointLSN, uptimeMs);
    }
}
