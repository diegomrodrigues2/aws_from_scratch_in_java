package com.mycloud.dynamodb.api;

import java.util.Objects;

/** Base class for all routable DynamoDB operations. */
public abstract class DynamoDBOperation {

    private final String tableId;
    private final String partitionKey;

    protected DynamoDBOperation(String tableId, String partitionKey) {
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
    }

    public String getTableId() { return tableId; }
    public String getPartitionKey() { return partitionKey; }
}
