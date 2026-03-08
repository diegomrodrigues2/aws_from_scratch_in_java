package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.TokenBucketState;

import java.util.Map;

/**
 * Parses a JSON string into a TokenBucketState.
 * Requirements: 8.9, 8.10, 8.11
 */
public class TokenBucketStateParser {

    public TokenBucketState parse(String json) {
        Map<String, Object> m = JsonUtil.parseObject(json);
        return new TokenBucketState(
                JsonUtil.getString(m, "tableId"),
                JsonUtil.getDouble(m, "availableReadTokens"),
                JsonUtil.getDouble(m, "availableWriteTokens"),
                JsonUtil.getDouble(m, "maxReadTokens"),
                JsonUtil.getDouble(m, "maxWriteTokens"),
                JsonUtil.getDouble(m, "readRefillRate"),
                JsonUtil.getDouble(m, "writeRefillRate"),
                JsonUtil.getLong(m, "lastRefillTimestamp")
        );
    }
}
