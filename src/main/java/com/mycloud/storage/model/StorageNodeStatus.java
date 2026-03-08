package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.NodeHealth;

import java.util.Objects;

public record StorageNodeStatus(
        String nodeId,
        String availabilityZone,
        NodeHealth health,
        long diskUsageBytes,
        long totalDiskBytes,
        long chunksStored,
        long lastHealthCheckAt,
        long uptimeMs
) {
    public StorageNodeStatus {
        Objects.requireNonNull(nodeId, "nodeId must not be null");
        Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        health = health == null ? NodeHealth.HEALTHY : health;
    }
}
