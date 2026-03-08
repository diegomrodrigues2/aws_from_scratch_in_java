package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

public class PutItemRequest extends DynamoDBOperation {

    private final String sortKey; // nullable
    private final Map<String, AttributeValue> item;
    private final String conditionExpression; // nullable

    public PutItemRequest(String tableId, String partitionKey,
                          Map<String, AttributeValue> item, String conditionExpression) {
        this(tableId, partitionKey, null, item, conditionExpression);
    }

    public PutItemRequest(String tableId, String partitionKey, String sortKey,
                          Map<String, AttributeValue> item, String conditionExpression) {
        super(tableId, partitionKey);
        this.sortKey = sortKey;
        this.item = Collections.unmodifiableMap(Objects.requireNonNull(item, "item must not be null"));
        this.conditionExpression = conditionExpression;
    }

    public String getSortKey() { return sortKey; }
    public Map<String, AttributeValue> getItem() { return item; }
    public String getConditionExpression() { return conditionExpression; }
}
