package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.ReplicaRole;
import com.mycloud.storage.model.enums.ReplicaStatus;

import java.util.Objects;

public record Replica(
        String replicaId,
        String storageNodeId,
        String availabilityZone,
        ReplicaRole role,
        ReplicaStatus status,
        long lastCommittedLSN
) {
    public Replica {
        Objects.requireNonNull(replicaId, "replicaId must not be null");
        Objects.requireNonNull(storageNodeId, "storageNodeId must not be null");
        Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        Objects.requireNonNull(role, "role must not be null");
        Objects.requireNonNull(status, "status must not be null");
    }
}
