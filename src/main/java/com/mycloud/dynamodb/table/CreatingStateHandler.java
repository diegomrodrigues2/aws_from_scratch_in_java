package com.mycloud.dynamodb.table;

import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.model.KeyRange;
import com.mycloud.dynamodb.model.Partition;
import com.mycloud.dynamodb.model.PartitionStatus;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaRole;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.model.Table;
import com.mycloud.dynamodb.model.TableStatus;
import com.mycloud.dynamodb.repository.PartitionRepository;
import com.mycloud.dynamodb.repository.ReplicationGroupRepository;

import java.util.List;
import java.util.UUID;

/**
 * Handles the {@link TableStatus#CREATING} state.
 *
 * <p>On entry, provisions one initial partition covering the full key range
 * [0, Long.MAX_VALUE] and a {@link ReplicationGroup} with three placeholder replicas.
 * Delete and Update operations are rejected while the table is being created.
 *
 * Requirements: 1.4, 1.6, 1.7, 1.8, 16.3
 */
public class CreatingStateHandler implements TableStateHandler {

    private final PartitionRepository partitionRepository;
    private final ReplicationGroupRepository replicationGroupRepository;

    public CreatingStateHandler(PartitionRepository partitionRepository,
                                ReplicationGroupRepository replicationGroupRepository) {
        this.partitionRepository = partitionRepository;
        this.replicationGroupRepository = replicationGroupRepository;
    }

    @Override
    public TableStatus getStatus() {
        return TableStatus.CREATING;
    }

    /**
     * Provisions the initial partition and replication group for the table.
     *
     * <p>Creates one partition covering the full hash key range [0, Long.MAX_VALUE]
     * and a ReplicationGroup with three BOOTSTRAPPING replicas spread across
     * availability zones az-1, az-2, az-3.
     */
    @Override
    public Table onEnter(Table table) {
        String groupId = UUID.randomUUID().toString();
        String partitionId = UUID.randomUUID().toString();

        List<Replica> replicas = List.of(
                new Replica(UUID.randomUUID().toString(), "node-placeholder-1", "az-1",
                        ReplicaRole.LEADER, ReplicaStatus.BOOTSTRAPPING, 0L),
                new Replica(UUID.randomUUID().toString(), "node-placeholder-2", "az-2",
                        ReplicaRole.FOLLOWER, ReplicaStatus.BOOTSTRAPPING, 0L),
                new Replica(UUID.randomUUID().toString(), "node-placeholder-3", "az-3",
                        ReplicaRole.FOLLOWER, ReplicaStatus.BOOTSTRAPPING, 0L));

        ReplicationGroup group = new ReplicationGroup(groupId, partitionId, replicas, null, 1L);
        replicationGroupRepository.save(group);

        Partition partition = new Partition(
                partitionId,
                table.getTableId(),
                new KeyRange(0L, Long.MAX_VALUE),
                groupId,
                PartitionStatus.ACTIVE,
                0L, 0L, 0L);
        partitionRepository.save(partition);

        return table;
    }

    @Override
    public Table onDescribe(Table table) {
        return table;
    }

    @Override
    public Table onDelete(Table table) {
        throw new ValidationException("Cannot delete table in CREATING state");
    }

    @Override
    public Table onUpdate(Table table) {
        throw new ValidationException("Cannot update table in CREATING state");
    }
}
