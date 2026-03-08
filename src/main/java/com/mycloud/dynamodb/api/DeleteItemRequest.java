package com.mycloud.dynamodb.api;

public class DeleteItemRequest extends DynamoDBOperation {

    private final String sortKey; // nullable
    private final String conditionExpression; // nullable

    public DeleteItemRequest(String tableId, String partitionKey,
                             String sortKey, String conditionExpression) {
        super(tableId, partitionKey);
        this.sortKey = sortKey;
        this.conditionExpression = conditionExpression;
    }

    public String getSortKey() { return sortKey; }
    public String getConditionExpression() { return conditionExpression; }
}
