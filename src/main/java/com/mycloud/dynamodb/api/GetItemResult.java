package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.Map;

public class GetItemResult {

    private final Map<String, AttributeValue> item; // null when item not found

    public GetItemResult(Map<String, AttributeValue> item) {
        this.item = item != null ? Collections.unmodifiableMap(item) : null;
    }

    public boolean isFound() { return item != null; }
    public Map<String, AttributeValue> getItem() { return item; }
}
