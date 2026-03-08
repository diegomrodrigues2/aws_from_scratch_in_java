package com.mycloud.dynamodb.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class ReplicationGroup {

    private final String groupId;
    private final String partitionId;
    private final List<Replica> replicas;
    private final String leaderId;
    private final long mapVersion;

    public ReplicationGroup(String groupId, String partitionId, List<Replica> replicas,
                            String leaderId, long mapVersion) {
        this.groupId = Objects.requireNonNull(groupId, "groupId must not be null");
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.replicas = Collections.unmodifiableList(
                Objects.requireNonNull(replicas, "replicas must not be null"));
        this.leaderId = leaderId;
        this.mapVersion = mapVersion;
    }

    public String getGroupId() { return groupId; }
    public String getPartitionId() { return partitionId; }
    public List<Replica> getReplicas() { return replicas; }
    /** May be null when no leader has been elected yet. */
    public String getLeaderId() { return leaderId; }
    public long getMapVersion() { return mapVersion; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ReplicationGroup)) return false;
        ReplicationGroup that = (ReplicationGroup) o;
        return mapVersion == that.mapVersion
                && Objects.equals(groupId, that.groupId)
                && Objects.equals(partitionId, that.partitionId)
                && Objects.equals(replicas, that.replicas)
                && Objects.equals(leaderId, that.leaderId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(groupId, partitionId, replicas, leaderId, mapVersion);
    }
}
