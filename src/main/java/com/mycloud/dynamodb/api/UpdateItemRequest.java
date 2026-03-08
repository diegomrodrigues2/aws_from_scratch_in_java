package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

public class UpdateItemRequest extends DynamoDBOperation {

    private final String sortKey; // nullable
    private final String updateExpression;
    private final Map<String, AttributeValue> expressionAttributeValues;
    private final String conditionExpression; // nullable

    public UpdateItemRequest(String tableId, String partitionKey, String sortKey,
                             String updateExpression,
                             Map<String, AttributeValue> expressionAttributeValues,
                             String conditionExpression) {
        super(tableId, partitionKey);
        this.sortKey = sortKey;
        this.updateExpression = Objects.requireNonNull(updateExpression, "updateExpression must not be null");
        this.expressionAttributeValues = Collections.unmodifiableMap(
                Objects.requireNonNull(expressionAttributeValues, "expressionAttributeValues must not be null"));
        this.conditionExpression = conditionExpression;
    }

    public String getSortKey() { return sortKey; }
    public String getUpdateExpression() { return updateExpression; }
    public Map<String, AttributeValue> getExpressionAttributeValues() { return expressionAttributeValues; }
    public String getConditionExpression() { return conditionExpression; }
}
