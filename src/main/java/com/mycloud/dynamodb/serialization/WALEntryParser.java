package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.WALEntry;

import java.util.Map;

/**
 * Parses a JSON string into a WALEntry.
 * Requirements: 4.9, 4.10, 4.11
 */
public class WALEntryParser {

    public WALEntry parse(String json) {
        Map<String, Object> m = JsonUtil.parseObject(json);
        Map<String, Object> itemRaw = JsonUtil.getMap(m, "item");
        return new WALEntry(
                JsonUtil.getLong(m, "lsn"),
                JsonUtil.getString(m, "partitionId"),
                OperationType.valueOf(JsonUtil.getString(m, "operationType")),
                JsonUtil.getString(m, "partitionKey"),
                JsonUtil.getString(m, "sortKey"),
                itemRaw == null ? null : AttributeValueCodec.decodeAttributeMap(itemRaw),
                JsonUtil.getLong(m, "timestamp"),
                JsonUtil.getString(m, "checksum")
        );
    }
}
