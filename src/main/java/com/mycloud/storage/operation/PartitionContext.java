package com.mycloud.storage.operation;

import com.mycloud.storage.metadata.PartitionInfo;
import com.mycloud.storage.model.Replica;

import java.util.Objects;

public record PartitionContext(
        String bucketId,
        String shardId,
        String leaderReplicaId,
        String leaderNodeId,
        String leaderAvailabilityZone
) {
    public PartitionContext {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(shardId, "shardId must not be null");
        Objects.requireNonNull(leaderReplicaId, "leaderReplicaId must not be null");
        Objects.requireNonNull(leaderNodeId, "leaderNodeId must not be null");
        Objects.requireNonNull(leaderAvailabilityZone, "leaderAvailabilityZone must not be null");
    }

    public static PartitionContext fromPartition(PartitionInfo partitionInfo) {
        Objects.requireNonNull(partitionInfo, "partitionInfo must not be null");
        String leaderId = partitionInfo.leaderId();
        Replica leader = partitionInfo.replicas().stream()
                .filter(replica -> replica.replicaId().equals(leaderId))
                .findFirst()
                .orElseGet(() -> partitionInfo.replicas().isEmpty()
                        ? null
                        : partitionInfo.replicas().get(0));
        if (leader == null) {
            throw new IllegalStateException("Partition has no replicas: " + partitionInfo.shardId());
        }
        return new PartitionContext(
                partitionInfo.bucketId(),
                partitionInfo.shardId(),
                leader.replicaId(),
                leader.storageNodeId(),
                leader.availabilityZone()
        );
    }
}
