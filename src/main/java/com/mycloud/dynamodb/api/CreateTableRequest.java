package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.StreamSpecification;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class CreateTableRequest {

    private final String accountId;
    private final String region;
    private final String tableName;
    private final KeySchema keySchema;
    private final ProvisionedThroughput throughput;
    private final List<LSIDefinition> localSecondaryIndexes;
    private final List<GSIDefinition> globalSecondaryIndexes;
    private final StreamSpecification streamSpec; // nullable

    public CreateTableRequest(String accountId, String region, String tableName,
                              KeySchema keySchema, ProvisionedThroughput throughput,
                              List<LSIDefinition> localSecondaryIndexes,
                              List<GSIDefinition> globalSecondaryIndexes,
                              StreamSpecification streamSpec) {
        this.accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        this.region = Objects.requireNonNull(region, "region must not be null");
        this.tableName = Objects.requireNonNull(tableName, "tableName must not be null");
        this.keySchema = Objects.requireNonNull(keySchema, "keySchema must not be null");
        this.throughput = Objects.requireNonNull(throughput, "throughput must not be null");
        this.localSecondaryIndexes = Collections.unmodifiableList(
                Objects.requireNonNull(localSecondaryIndexes, "localSecondaryIndexes must not be null"));
        this.globalSecondaryIndexes = Collections.unmodifiableList(
                Objects.requireNonNull(globalSecondaryIndexes, "globalSecondaryIndexes must not be null"));
        this.streamSpec = streamSpec;
    }

    public String getAccountId() { return accountId; }
    public String getRegion() { return region; }
    public String getTableName() { return tableName; }
    public KeySchema getKeySchema() { return keySchema; }
    public ProvisionedThroughput getThroughput() { return throughput; }
    public List<LSIDefinition> getLocalSecondaryIndexes() { return localSecondaryIndexes; }
    public List<GSIDefinition> getGlobalSecondaryIndexes() { return globalSecondaryIndexes; }
    public StreamSpecification getStreamSpec() { return streamSpec; }
}
