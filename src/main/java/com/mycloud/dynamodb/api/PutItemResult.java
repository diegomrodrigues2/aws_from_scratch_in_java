package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.Map;

public class PutItemResult {

    private final Map<String, AttributeValue> oldItem; // nullable — present when ReturnValues requested

    public PutItemResult(Map<String, AttributeValue> oldItem) {
        this.oldItem = oldItem != null ? Collections.unmodifiableMap(oldItem) : null;
    }

    public Map<String, AttributeValue> getOldItem() { return oldItem; }
}
