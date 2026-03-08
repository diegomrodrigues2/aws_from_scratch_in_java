package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.WALEntry;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a WALEntry to JSON.
 * Requirements: 4.9, 4.10, 4.11
 */
public class WALEntrySerializer {

    public String serialize(WALEntry entry) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lsn", entry.getLsn());
        m.put("partitionId", entry.getPartitionId());
        m.put("operationType", entry.getOperationType().name());
        m.put("partitionKey", entry.getPartitionKey());
        m.put("sortKey", entry.getSortKey());
        m.put("item", AttributeValueCodec.encodeAttributeMap(entry.getItem()));
        m.put("timestamp", entry.getTimestamp());
        m.put("checksum", entry.getChecksum());
        return JsonUtil.toJson(m);
    }
}
