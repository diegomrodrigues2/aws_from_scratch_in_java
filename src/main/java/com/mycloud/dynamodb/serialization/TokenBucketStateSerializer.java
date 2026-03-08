package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.TokenBucketState;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a TokenBucketState to JSON.
 * Requirements: 8.9, 8.10, 8.11
 */
public class TokenBucketStateSerializer {

    public String serialize(TokenBucketState state) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tableId", state.getTableId());
        m.put("availableReadTokens", state.getAvailableReadTokens());
        m.put("availableWriteTokens", state.getAvailableWriteTokens());
        m.put("maxReadTokens", state.getMaxReadTokens());
        m.put("maxWriteTokens", state.getMaxWriteTokens());
        m.put("readRefillRate", state.getReadRefillRate());
        m.put("writeRefillRate", state.getWriteRefillRate());
        m.put("lastRefillTimestamp", state.getLastRefillTimestamp());
        return JsonUtil.toJson(m);
    }
}
