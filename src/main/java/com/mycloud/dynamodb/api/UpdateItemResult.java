package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.Map;

public class UpdateItemResult {

    private final Map<String, AttributeValue> updatedItem; // nullable

    public UpdateItemResult(Map<String, AttributeValue> updatedItem) {
        this.updatedItem = updatedItem != null ? Collections.unmodifiableMap(updatedItem) : null;
    }

    public Map<String, AttributeValue> getUpdatedItem() { return updatedItem; }
}
