package com.mycloud.dynamodb.api;

import java.util.Objects;

public class GetItemRequest extends DynamoDBOperation {

    private final String sortKey; // nullable
    private final boolean consistentRead;
    private final String projectionExpression; // nullable

    public GetItemRequest(String tableId, String partitionKey, String sortKey,
                          boolean consistentRead, String projectionExpression) {
        super(tableId, partitionKey);
        this.sortKey = sortKey;
        this.consistentRead = consistentRead;
        this.projectionExpression = projectionExpression;
    }

    public String getSortKey() { return sortKey; }
    public boolean isConsistentRead() { return consistentRead; }
    public String getProjectionExpression() { return projectionExpression; }
}
