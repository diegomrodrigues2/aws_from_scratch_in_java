package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.Item;

import java.util.Map;

/**
 * Parses a JSON string into an Item.
 * Requirements: 9.11, 9.12, 9.13
 */
public class ItemParser {

    public Item parse(String json) {
        Map<String, Object> m = JsonUtil.parseObject(json);
        Map<String, Object> attrsRaw = JsonUtil.getMap(m, "attributes");
        Map<String, AttributeValue> attributes = attrsRaw == null
                ? new java.util.LinkedHashMap<>()
                : AttributeValueCodec.decodeAttributeMap(attrsRaw);
        return new Item(
                JsonUtil.getString(m, "partitionKey"),
                JsonUtil.getString(m, "sortKey"),
                attributes
        );
    }
}
