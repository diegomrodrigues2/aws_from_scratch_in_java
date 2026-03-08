package com.mycloud.dynamodb.table;

import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.StreamSpecification;
import com.mycloud.dynamodb.model.Table;
import com.mycloud.dynamodb.model.TableStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Fluent builder for constructing a {@link Table} step by step.
 *
 * <p>Required fields: {@code tableName}, {@code keySchema}, {@code throughput}.
 * If {@code tableId} is not set, a random UUID is generated on {@link #build()}.
 */
public class TableBuilder {

    private String tableId;
    private String accountId;
    private String region;
    private String tableName;
    private KeySchema keySchema;
    private ProvisionedThroughput throughput;
    private final List<LSIDefinition> lsiDefinitions = new ArrayList<>();
    private final List<GSIDefinition> gsiDefinitions = new ArrayList<>();
    private StreamSpecification streamSpec;

    public TableBuilder tableId(String tableId) {
        this.tableId = tableId;
        return this;
    }

    public TableBuilder accountId(String accountId) {
        this.accountId = accountId;
        return this;
    }

    public TableBuilder region(String region) {
        this.region = region;
        return this;
    }

    public TableBuilder tableName(String tableName) {
        this.tableName = tableName;
        return this;
    }

    public TableBuilder keySchema(KeySchema keySchema) {
        this.keySchema = keySchema;
        return this;
    }

    public TableBuilder keySchema(AttributeDefinition partitionKey, AttributeDefinition sortKey) {
        this.keySchema = new KeySchema(partitionKey, sortKey);
        return this;
    }

    public TableBuilder throughput(ProvisionedThroughput throughput) {
        this.throughput = throughput;
        return this;
    }

    public TableBuilder throughput(long rcu, long wcu) {
        this.throughput = new ProvisionedThroughput(rcu, wcu);
        return this;
    }

    public TableBuilder addLSI(LSIDefinition lsi) {
        this.lsiDefinitions.add(lsi);
        return this;
    }

    public TableBuilder addGSI(GSIDefinition gsi) {
        this.gsiDefinitions.add(gsi);
        return this;
    }

    public TableBuilder streamSpec(StreamSpecification streamSpec) {
        this.streamSpec = streamSpec;
        return this;
    }

    /**
     * Validates required fields and builds the {@link Table}.
     *
     * @throws IllegalStateException if {@code tableName}, {@code keySchema}, or {@code throughput} is null
     */
    public Table build() {
        if (tableName == null) throw new IllegalStateException("tableName must not be null");
        if (keySchema == null) throw new IllegalStateException("keySchema must not be null");
        if (throughput == null) throw new IllegalStateException("throughput must not be null");

        String resolvedTableId = (tableId != null) ? tableId : UUID.randomUUID().toString();
        String resolvedAccountId = (accountId != null) ? accountId : "";
        String resolvedRegion = (region != null) ? region : "";

        return new Table(
                resolvedTableId,
                resolvedAccountId,
                resolvedRegion,
                tableName,
                keySchema,
                throughput,
                TableStatus.CREATING,
                Collections.unmodifiableList(new ArrayList<>(lsiDefinitions)),
                Collections.unmodifiableList(new ArrayList<>(gsiDefinitions)),
                streamSpec,
                System.currentTimeMillis()
        );
    }
}
