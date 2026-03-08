package com.mycloud.dynamodb.table;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.TableDescription;
import com.mycloud.dynamodb.exception.ResourceNotFoundException;
import com.mycloud.dynamodb.exception.TableAlreadyExistsException;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.index.IndexManager;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.metadata.PartitionInfo;
import com.mycloud.dynamodb.metadata.PartitionMapUpdate;
import com.mycloud.dynamodb.model.Partition;
import com.mycloud.dynamodb.model.PartitionStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.model.Table;
import com.mycloud.dynamodb.model.TableStatus;
import com.mycloud.dynamodb.repository.PartitionRepository;
import com.mycloud.dynamodb.repository.ReplicationGroupRepository;
import com.mycloud.dynamodb.repository.TableRepository;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Manages the full lifecycle of DynamoDB tables: create, describe, and delete.
 *
 * <p>Uses the State pattern via {@link TableStateHandler} to delegate per-state
 * behaviour, and integrates with {@link MetadataService} to keep the partition map
 * consistent with the table's lifecycle.
 *
 * Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.6, 1.7, 1.9
 */
public class TableManager {

    private static final Pattern VALID_TABLE_NAME = Pattern.compile("[a-zA-Z0-9._-]+");
    private static final int TABLE_NAME_MIN_LENGTH = 3;
    private static final int TABLE_NAME_MAX_LENGTH = 255;

    private final TableRepository tableRepository;
    private final PartitionRepository partitionRepository;
    private final MetadataService metadataService;
    private final Map<TableStatus, TableStateHandler> handlers;
    /** Nullable — when set, LSI definitions are registered on table creation. */
    private final IndexManager indexManager;

    public TableManager(TableRepository tableRepository,
                        PartitionRepository partitionRepository,
                        ReplicationGroupRepository replicationGroupRepository,
                        MetadataService metadataService) {
        this(tableRepository, partitionRepository, replicationGroupRepository, metadataService, null);
    }

    public TableManager(TableRepository tableRepository,
                        PartitionRepository partitionRepository,
                        ReplicationGroupRepository replicationGroupRepository,
                        MetadataService metadataService,
                        IndexManager indexManager) {
        this.tableRepository = tableRepository;
        this.partitionRepository = partitionRepository;
        this.metadataService = metadataService;
        this.indexManager = indexManager;
        this.handlers = buildHandlers(partitionRepository, replicationGroupRepository, metadataService);
    }

    private static Map<TableStatus, TableStateHandler> buildHandlers(
            PartitionRepository partitionRepository,
            ReplicationGroupRepository replicationGroupRepository,
            MetadataService metadataService) {
        Map<TableStatus, TableStateHandler> map = new EnumMap<>(TableStatus.class);
        map.put(TableStatus.CREATING, new CreatingStateHandler(partitionRepository, replicationGroupRepository));
        map.put(TableStatus.ACTIVE, new ActiveStateHandler());
        map.put(TableStatus.UPDATING, new UpdatingStateHandler());
        map.put(TableStatus.DELETING, new DeletingStateHandler(partitionRepository, replicationGroupRepository, metadataService));
        return map;
    }

    /**
     * Creates a new table.
     *
     * <ol>
     *   <li>Validates the table name (3-255 chars, {@code [a-zA-Z0-9._-]+}).</li>
     *   <li>Checks uniqueness within the account and region.</li>
     *   <li>Builds the table in CREATING state, provisions partitions and replication groups.</li>
     *   <li>Transitions to ACTIVE and registers partitions in the MetadataService.</li>
     * </ol>
     *
     * @param request the create table request
     * @return a description of the newly created table
     * @throws ValidationException          if the table name is invalid
     * @throws TableAlreadyExistsException  if a table with the same name already exists
     */
    public TableDescription createTable(CreateTableRequest request) {
        validateTableName(request.getTableName());

        tableRepository.findByAccountAndName(request.getAccountId(), request.getRegion(), request.getTableName())
                .ifPresent(existing -> {
                    throw new TableAlreadyExistsException(request.getTableName());
                });

        Table table = new TableBuilder()
                .accountId(request.getAccountId())
                .region(request.getRegion())
                .tableName(request.getTableName())
                .keySchema(request.getKeySchema())
                .throughput(request.getThroughput())
                .streamSpec(request.getStreamSpec())
                .build();

        for (var lsi : request.getLocalSecondaryIndexes()) {
            table = rebuildWithLsi(table, lsi);
        }
        for (var gsi : request.getGlobalSecondaryIndexes()) {
            table = rebuildWithGsi(table, gsi);
        }

        tableRepository.save(table);

        // Provision partition and replication group
        handlers.get(TableStatus.CREATING).onEnter(table);

        // Transition to ACTIVE
        table = TableStateHandlerSupport.withStatus(table, TableStatus.ACTIVE);
        tableRepository.save(table);
        handlers.get(TableStatus.ACTIVE).onEnter(table);

        // Register partitions in MetadataService
        registerPartitionsInMetadata(table);

        // Register LSI and GSI definitions with IndexManager so queries and CDC updates work.
        // Use tableName as the key because QueryRequest.getTableId() carries the table name.
        if (indexManager != null) {
            String pkAttrName = request.getKeySchema().getPartitionKey().getAttributeName();
            String skAttrName = request.getKeySchema().hasSortKey()
                    ? request.getKeySchema().getSortKey().getAttributeName() : null;
            for (var lsi : request.getLocalSecondaryIndexes()) {
                indexManager.createLocalSecondaryIndex(
                        request.getTableName(), lsi, pkAttrName, skAttrName);
            }
            for (var gsi : request.getGlobalSecondaryIndexes()) {
                indexManager.createGlobalSecondaryIndex(request.getTableName(), gsi);
            }
        }

        return toDescription(table);
    }

    /**
     * Returns the current description of a table.
     *
     * @throws ResourceNotFoundException if no table with the given name exists
     */
    public TableDescription describeTable(String accountId, String region, String tableName) {
        Table table = findTableOrThrow(accountId, region, tableName);
        return toDescription(table);
    }

    /**
     * Deletes a table. The table must be in ACTIVE state; any other state causes a
     * {@link ValidationException}.
     *
     * @throws ResourceNotFoundException if the table does not exist
     * @throws ValidationException       if the table is not in ACTIVE state
     */
    public void deleteTable(String accountId, String region, String tableName) {
        Table table = findTableOrThrow(accountId, region, tableName);

        TableStateHandler currentHandler = handlers.get(table.getStatus());
        // onDelete validates state and returns table with DELETING status
        table = currentHandler.onDelete(table);

        tableRepository.save(table);

        // Clean up partitions, replication groups, and metadata entries
        handlers.get(TableStatus.DELETING).onEnter(table);

        // Remove the table record once all resources are released
        tableRepository.delete(table.getTableId());
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private void validateTableName(String name) {
        if (name == null
                || name.length() < TABLE_NAME_MIN_LENGTH
                || name.length() > TABLE_NAME_MAX_LENGTH
                || !VALID_TABLE_NAME.matcher(name).matches()) {
            throw new ValidationException(
                    "Table name must be 3-255 characters and match [a-zA-Z0-9._-]: " + name);
        }
    }

    private Table findTableOrThrow(String accountId, String region, String tableName) {
        return tableRepository.findByAccountAndName(accountId, region, tableName)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Table not found: " + tableName));
    }

    private void registerPartitionsInMetadata(Table table) {
        List<Partition> partitions = partitionRepository.findByTableId(table.getTableId());
        for (Partition partition : partitions) {
            PartitionInfo info = buildPartitionInfo(partition, table.getTableId());
            metadataService.updatePartitionMap(
                    table.getTableId(),
                    new PartitionMapUpdate(
                            partition.getPartitionId(),
                            partition.getKeyRange().getStartHash(),
                            info,
                            PartitionMapUpdate.UpdateType.ADD));
        }
    }

    private PartitionInfo buildPartitionInfo(Partition partition, String tableId) {
        return new PartitionInfo(
                partition.getPartitionId(),
                tableId,
                partition.getKeyRange(),
                partition.getReplicationGroupId(),
                null,           // no leader elected yet
                List.of(),      // replicas resolved lazily via ReplicationGroup
                PartitionStatus.ACTIVE,
                0L);
    }

    private TableDescription toDescription(Table table) {
        int partitionCount = partitionRepository.findByTableId(table.getTableId()).size();
        return new TableDescription(
                table.getTableId(),
                table.getTableName(),
                table.getKeySchema(),
                table.getThroughput(),
                table.getStatus(),
                partitionCount,
                table.getLocalSecondaryIndexes(),
                table.getGlobalSecondaryIndexes(),
                table.getStreamSpec(),
                table.getCreatedAt());
    }

    // TableBuilder does not expose addLSI/addGSI after build, so we rebuild the Table
    // with the full index lists from the request using the copy constructor pattern.
    private Table rebuildWithLsi(Table table, com.mycloud.dynamodb.model.LSIDefinition lsi) {
        var builder = copyToBuilder(table);
        builder.addLSI(lsi);
        return builder.build();
    }

    private Table rebuildWithGsi(Table table, com.mycloud.dynamodb.model.GSIDefinition gsi) {
        var builder = copyToBuilder(table);
        for (var l : table.getLocalSecondaryIndexes()) builder.addLSI(l);
        for (var g : table.getGlobalSecondaryIndexes()) builder.addGSI(g);
        builder.addGSI(gsi);
        return builder.build();
    }

    private TableBuilder copyToBuilder(Table table) {
        return new TableBuilder()
                .tableId(table.getTableId())
                .accountId(table.getAccountId())
                .region(table.getRegion())
                .tableName(table.getTableName())
                .keySchema(table.getKeySchema())
                .throughput(table.getThroughput())
                .streamSpec(table.getStreamSpec());
    }
}
