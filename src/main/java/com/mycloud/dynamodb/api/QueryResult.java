package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class QueryResult {

    private final List<Map<String, AttributeValue>> items;
    private final int count;
    private final String lastEvaluatedKey; // nullable — null when no more pages

    public QueryResult(List<Map<String, AttributeValue>> items, String lastEvaluatedKey) {
        this.items = Collections.unmodifiableList(Objects.requireNonNull(items, "items must not be null"));
        this.count = items.size();
        this.lastEvaluatedKey = lastEvaluatedKey;
    }

    public List<Map<String, AttributeValue>> getItems() { return items; }
    public int getCount() { return count; }
    /** Null when all results fit in a single page. */
    public String getLastEvaluatedKey() { return lastEvaluatedKey; }
}
