package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.StreamSpecification;
import com.mycloud.dynamodb.model.TableStatus;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class TableDescription {

    private final String tableId;
    private final String tableName;
    private final KeySchema keySchema;
    private final ProvisionedThroughput throughput;
    private final TableStatus status;
    private final int partitionCount;
    private final List<LSIDefinition> localSecondaryIndexes;
    private final List<GSIDefinition> globalSecondaryIndexes;
    private final StreamSpecification streamSpec;
    private final long createdAt;

    public TableDescription(String tableId, String tableName, KeySchema keySchema,
                            ProvisionedThroughput throughput, TableStatus status,
                            int partitionCount, List<LSIDefinition> localSecondaryIndexes,
                            List<GSIDefinition> globalSecondaryIndexes,
                            StreamSpecification streamSpec, long createdAt) {
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.tableName = Objects.requireNonNull(tableName, "tableName must not be null");
        this.keySchema = Objects.requireNonNull(keySchema, "keySchema must not be null");
        this.throughput = Objects.requireNonNull(throughput, "throughput must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.partitionCount = partitionCount;
        this.localSecondaryIndexes = Collections.unmodifiableList(
                Objects.requireNonNull(localSecondaryIndexes, "localSecondaryIndexes must not be null"));
        this.globalSecondaryIndexes = Collections.unmodifiableList(
                Objects.requireNonNull(globalSecondaryIndexes, "globalSecondaryIndexes must not be null"));
        this.streamSpec = streamSpec;
        this.createdAt = createdAt;
    }

    public String getTableId() { return tableId; }
    public String getTableName() { return tableName; }
    public KeySchema getKeySchema() { return keySchema; }
    public ProvisionedThroughput getThroughput() { return throughput; }
    public TableStatus getStatus() { return status; }
    public int getPartitionCount() { return partitionCount; }
    public List<LSIDefinition> getLocalSecondaryIndexes() { return localSecondaryIndexes; }
    public List<GSIDefinition> getGlobalSecondaryIndexes() { return globalSecondaryIndexes; }
    public StreamSpecification getStreamSpec() { return streamSpec; }
    public long getCreatedAt() { return createdAt; }
}
