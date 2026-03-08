package com.mycloud.dynamodb.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class Table {

    private final String tableId;
    private final String accountId;
    private final String region;
    private final String tableName;
    private final KeySchema keySchema;
    private final ProvisionedThroughput throughput;
    private final TableStatus status;
    private final List<LSIDefinition> localSecondaryIndexes;
    private final List<GSIDefinition> globalSecondaryIndexes;
    private final StreamSpecification streamSpec;
    private final long createdAt;

    public Table(String tableId, String accountId, String region, String tableName,
                 KeySchema keySchema, ProvisionedThroughput throughput, TableStatus status,
                 List<LSIDefinition> localSecondaryIndexes, List<GSIDefinition> globalSecondaryIndexes,
                 StreamSpecification streamSpec, long createdAt) {
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        this.region = Objects.requireNonNull(region, "region must not be null");
        this.tableName = Objects.requireNonNull(tableName, "tableName must not be null");
        this.keySchema = Objects.requireNonNull(keySchema, "keySchema must not be null");
        this.throughput = Objects.requireNonNull(throughput, "throughput must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.localSecondaryIndexes = Collections.unmodifiableList(
                Objects.requireNonNull(localSecondaryIndexes, "localSecondaryIndexes must not be null"));
        this.globalSecondaryIndexes = Collections.unmodifiableList(
                Objects.requireNonNull(globalSecondaryIndexes, "globalSecondaryIndexes must not be null"));
        this.streamSpec = streamSpec;
        this.createdAt = createdAt;
    }

    public String getTableId() { return tableId; }
    public String getAccountId() { return accountId; }
    public String getRegion() { return region; }
    public String getTableName() { return tableName; }
    public KeySchema getKeySchema() { return keySchema; }
    public ProvisionedThroughput getThroughput() { return throughput; }
    public TableStatus getStatus() { return status; }
    public List<LSIDefinition> getLocalSecondaryIndexes() { return localSecondaryIndexes; }
    public List<GSIDefinition> getGlobalSecondaryIndexes() { return globalSecondaryIndexes; }
    /** May be null when streams are not configured. */
    public StreamSpecification getStreamSpec() { return streamSpec; }
    public long getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Table)) return false;
        Table that = (Table) o;
        return createdAt == that.createdAt
                && Objects.equals(tableId, that.tableId)
                && Objects.equals(accountId, that.accountId)
                && Objects.equals(region, that.region)
                && Objects.equals(tableName, that.tableName)
                && Objects.equals(keySchema, that.keySchema)
                && Objects.equals(throughput, that.throughput)
                && status == that.status
                && Objects.equals(localSecondaryIndexes, that.localSecondaryIndexes)
                && Objects.equals(globalSecondaryIndexes, that.globalSecondaryIndexes)
                && Objects.equals(streamSpec, that.streamSpec);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tableId, accountId, region, tableName, keySchema, throughput,
                status, localSecondaryIndexes, globalSecondaryIndexes, streamSpec, createdAt);
    }
}
