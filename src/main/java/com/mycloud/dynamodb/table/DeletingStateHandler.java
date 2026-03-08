package com.mycloud.dynamodb.table;

import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.metadata.PartitionMapUpdate;
import com.mycloud.dynamodb.model.Partition;
import com.mycloud.dynamodb.model.Table;
import com.mycloud.dynamodb.model.TableStatus;
import com.mycloud.dynamodb.repository.PartitionRepository;
import com.mycloud.dynamodb.repository.ReplicationGroupRepository;

import java.util.List;

/**
 * Handles the {@link TableStatus#DELETING} state.
 *
 * <p>On entry, releases all partitions and replication groups associated with the
 * table and removes each partition from the {@link MetadataService} partition map.
 * Further Delete or Update operations are rejected.
 *
 * Requirements: 1.4, 1.6, 1.7, 1.8, 16.3
 */
public class DeletingStateHandler implements TableStateHandler {

    private final PartitionRepository partitionRepository;
    private final ReplicationGroupRepository replicationGroupRepository;
    private final MetadataService metadataService;

    public DeletingStateHandler(PartitionRepository partitionRepository,
                                ReplicationGroupRepository replicationGroupRepository,
                                MetadataService metadataService) {
        this.partitionRepository = partitionRepository;
        this.replicationGroupRepository = replicationGroupRepository;
        this.metadataService = metadataService;
    }

    @Override
    public TableStatus getStatus() {
        return TableStatus.DELETING;
    }

    /**
     * Releases all partitions and replication groups, then removes each partition
     * from the MetadataService partition map.
     */
    @Override
    public Table onEnter(Table table) {
        List<Partition> partitions = partitionRepository.findByTableId(table.getTableId());

        for (Partition partition : partitions) {
            replicationGroupRepository.delete(partition.getReplicationGroupId());

            metadataService.updatePartitionMap(
                    table.getTableId(),
                    new PartitionMapUpdate(
                            partition.getPartitionId(),
                            partition.getKeyRange().getStartHash(),
                            null,
                            PartitionMapUpdate.UpdateType.REMOVE));

            partitionRepository.delete(partition.getPartitionId());
        }

        return table;
    }

    @Override
    public Table onDescribe(Table table) {
        return table;
    }

    @Override
    public Table onDelete(Table table) {
        throw new ValidationException("Table is already being deleted");
    }

    @Override
    public Table onUpdate(Table table) {
        throw new ValidationException("Cannot update table in DELETING state");
    }
}
