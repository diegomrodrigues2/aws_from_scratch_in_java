package com.mycloud.dynamodb.model;

import java.util.Objects;

public class Replica {

    private final String replicaId;
    private final String storageNodeId;
    private final String availabilityZone;
    private final ReplicaRole role;
    private final ReplicaStatus status;
    private final long lastCommittedLSN;

    public Replica(String replicaId, String storageNodeId, String availabilityZone,
                   ReplicaRole role, ReplicaStatus status, long lastCommittedLSN) {
        this.replicaId = Objects.requireNonNull(replicaId, "replicaId must not be null");
        this.storageNodeId = Objects.requireNonNull(storageNodeId, "storageNodeId must not be null");
        this.availabilityZone = Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        this.role = Objects.requireNonNull(role, "role must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.lastCommittedLSN = lastCommittedLSN;
    }

    public String getReplicaId() { return replicaId; }
    public String getStorageNodeId() { return storageNodeId; }
    public String getAvailabilityZone() { return availabilityZone; }
    public ReplicaRole getRole() { return role; }
    public ReplicaStatus getStatus() { return status; }
    public long getLastCommittedLSN() { return lastCommittedLSN; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Replica)) return false;
        Replica that = (Replica) o;
        return lastCommittedLSN == that.lastCommittedLSN
                && Objects.equals(replicaId, that.replicaId)
                && Objects.equals(storageNodeId, that.storageNodeId)
                && Objects.equals(availabilityZone, that.availabilityZone)
                && role == that.role && status == that.status;
    }

    @Override
    public int hashCode() {
        return Objects.hash(replicaId, storageNodeId, availabilityZone, role, status, lastCommittedLSN);
    }
}
