package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

public class QueryRequest extends DynamoDBOperation {

    private final String keyConditionExpression;
    private final Map<String, AttributeValue> expressionAttributeValues;
    private final boolean consistentRead;
    private final String projectionExpression; // nullable
    private final String indexName; // nullable — set when querying an LSI or GSI
    private final Integer limit; // nullable — no limit when null

    public QueryRequest(String tableId, String partitionKey, String keyConditionExpression,
                        Map<String, AttributeValue> expressionAttributeValues,
                        boolean consistentRead, String projectionExpression,
                        String indexName, Integer limit) {
        super(tableId, partitionKey);
        this.keyConditionExpression = Objects.requireNonNull(keyConditionExpression,
                "keyConditionExpression must not be null");
        this.expressionAttributeValues = Collections.unmodifiableMap(
                Objects.requireNonNull(expressionAttributeValues, "expressionAttributeValues must not be null"));
        this.consistentRead = consistentRead;
        this.projectionExpression = projectionExpression;
        this.indexName = indexName;
        this.limit = limit;
    }

    public String getKeyConditionExpression() { return keyConditionExpression; }
    public Map<String, AttributeValue> getExpressionAttributeValues() { return expressionAttributeValues; }
    public boolean isConsistentRead() { return consistentRead; }
    public String getProjectionExpression() { return projectionExpression; }
    public String getIndexName() { return indexName; }
    public Integer getLimit() { return limit; }
}
