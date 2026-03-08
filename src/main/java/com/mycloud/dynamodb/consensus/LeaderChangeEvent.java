package com.mycloud.dynamodb.consensus;

import java.util.Objects;

/**
 * Event published when leadership changes within a ReplicationGroup.
 *
 * <p>Observers (MetadataService, RequestRouters, AutoAdmin) receive this event
 * to invalidate caches and update routing tables.
 *
 * <p>When {@code partitionUnavailable} is {@code true}, all replicas are unresponsive
 * and {@code newLeaderId} will be {@code null}.
 *
 * Requirements: 7.7, 7.8, 7.9
 */
public final class LeaderChangeEvent {

    private final String replicationGroupId;
    private final String partitionId;
    private final String previousLeaderId;
    private final String newLeaderId;
    private final boolean partitionUnavailable;

    public LeaderChangeEvent(String replicationGroupId, String partitionId,
                             String previousLeaderId, String newLeaderId,
                             boolean partitionUnavailable) {
        this.replicationGroupId = Objects.requireNonNull(replicationGroupId,
                "replicationGroupId must not be null");
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.previousLeaderId = previousLeaderId;
        this.newLeaderId = newLeaderId;
        this.partitionUnavailable = partitionUnavailable;
    }

    public String getReplicationGroupId() { return replicationGroupId; }
    public String getPartitionId() { return partitionId; }

    /** The previous leader's replica ID; may be {@code null} if there was no prior leader. */
    public String getPreviousLeaderId() { return previousLeaderId; }

    /** The new leader's replica ID; {@code null} when partition becomes unavailable. */
    public String getNewLeaderId() { return newLeaderId; }

    /** {@code true} when all replicas are unresponsive and the partition is unavailable. */
    public boolean isPartitionUnavailable() { return partitionUnavailable; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LeaderChangeEvent)) return false;
        LeaderChangeEvent that = (LeaderChangeEvent) o;
        return partitionUnavailable == that.partitionUnavailable
                && Objects.equals(replicationGroupId, that.replicationGroupId)
                && Objects.equals(partitionId, that.partitionId)
                && Objects.equals(previousLeaderId, that.previousLeaderId)
                && Objects.equals(newLeaderId, that.newLeaderId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(replicationGroupId, partitionId, previousLeaderId,
                newLeaderId, partitionUnavailable);
    }

    @Override
    public String toString() {
        return "LeaderChangeEvent{replicationGroupId='" + replicationGroupId
                + "', partitionId='" + partitionId
                + "', previousLeaderId='" + previousLeaderId
                + "', newLeaderId='" + newLeaderId
                + "', partitionUnavailable=" + partitionUnavailable + "}";
    }
}
