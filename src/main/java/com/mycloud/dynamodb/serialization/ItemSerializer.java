package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.Item;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes an Item to JSON.
 * Requirements: 9.11, 9.12, 9.13
 */
public class ItemSerializer {

    public String serialize(Item item) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("partitionKey", item.getPartitionKey());
        m.put("sortKey", item.getSortKey());
        m.put("attributes", AttributeValueCodec.encodeAttributeMap(item.getAttributes()));
        return JsonUtil.toJson(m);
    }
}
