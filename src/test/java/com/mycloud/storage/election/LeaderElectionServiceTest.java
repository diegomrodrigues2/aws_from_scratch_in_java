package com.mycloud.storage.election;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.metadata.PartitionInfo;
import com.mycloud.storage.metadata.PartitionMapUpdate;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.MetadataPartition;
import com.mycloud.storage.model.Replica;
import com.mycloud.storage.model.ReplicationGroup;
import com.mycloud.storage.model.enums.ReplicaRole;
import com.mycloud.storage.model.enums.ReplicaStatus;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeaderElectionServiceTest {

    @Test
    void electsReplicaWithHighestLsnAndRenewsLease() {
        StorageServiceContext context = StorageTestSupport.createContext();
        BucketDirectoryEntry bucket = StorageTestSupport.createBucket(context, "leader-bucket");
        PartitionInfo partition = context.metadataService().findPartitionByShardId(bucket.bucketId() + "-shard-0").orElseThrow();

        List<Replica> updatedReplicas = List.of(
                new Replica(partition.replicas().get(0).replicaId(), partition.replicas().get(0).storageNodeId(), "az-1", ReplicaRole.LEADER, ReplicaStatus.HEALTHY, 5L),
                new Replica(partition.replicas().get(1).replicaId(), partition.replicas().get(1).storageNodeId(), "az-2", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 20L),
                new Replica(partition.replicas().get(2).replicaId(), partition.replicas().get(2).storageNodeId(), "az-3", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 10L)
        );
        MetadataPartition updatedPartition = new MetadataPartition(
                partition.bucketId(),
                partition.rangeStart(),
                partition.rangeEnd(),
                partition.shardId(),
                partition.epoch(),
                partition.splitState(),
                new ReplicationGroup(partition.replicationGroup().groupId(), partition.shardId(), updatedReplicas, updatedReplicas.get(0).replicaId(), 1L)
        );
        context.metadataService().updatePartitionMap(bucket.bucketId(), new PartitionMapUpdate(
                updatedPartition.shardId(),
                updatedPartition.rangeStart(),
                updatedPartition,
                PartitionMapUpdate.UpdateType.UPDATE
        ));

        AtomicReference<LeaderChangeEvent> event = new AtomicReference<>();
        context.leaderElectionService().registerObserver(event::set);
        ElectionResult result = context.leaderElectionService().electLeader(updatedPartition.replicationGroup().groupId());

        assertTrue(result.elected());
        assertEquals(updatedReplicas.get(1).replicaId(), result.leaderId());
        assertTrue(context.leaderElectionService().renewLease(updatedPartition.replicationGroup().groupId(), result.leaderId()));
        assertEquals(result.leaderId(), event.get().newLeaderId());
    }

    @Test
    void failsWhenNoHealthyReplicasRemain() {
        StorageServiceContext context = StorageTestSupport.createContext();
        BucketDirectoryEntry bucket = StorageTestSupport.createBucket(context, "leader-failure-bucket");
        PartitionInfo partition = context.metadataService().findPartitionByShardId(bucket.bucketId() + "-shard-0").orElseThrow();
        List<Replica> replicas = partition.replicas().stream()
                .map(replica -> new Replica(replica.replicaId(), replica.storageNodeId(), replica.availabilityZone(),
                        replica.role(), ReplicaStatus.UNHEALTHY, replica.lastCommittedLSN()))
                .toList();
        MetadataPartition unhealthyPartition = new MetadataPartition(
                partition.bucketId(),
                partition.rangeStart(),
                partition.rangeEnd(),
                partition.shardId(),
                partition.epoch(),
                partition.splitState(),
                new ReplicationGroup(partition.replicationGroup().groupId(), partition.shardId(), replicas, replicas.get(0).replicaId(), 1L)
        );
        context.metadataService().updatePartitionMap(bucket.bucketId(), new PartitionMapUpdate(
                unhealthyPartition.shardId(),
                unhealthyPartition.rangeStart(),
                unhealthyPartition,
                PartitionMapUpdate.UpdateType.UPDATE
        ));

        ElectionResult result = context.leaderElectionService().electLeader(unhealthyPartition.replicationGroup().groupId());

        assertFalse(result.elected());
    }
}
