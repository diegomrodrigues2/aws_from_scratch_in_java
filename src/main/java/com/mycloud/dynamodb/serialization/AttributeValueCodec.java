package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Shared encode/decode helpers for AttributeValue used by multiple serializers.
 */
final class AttributeValueCodec {

    private AttributeValueCodec() {}

    static Map<String, Object> encode(AttributeValue av) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", av.getType().name());
        m.put("value", av.getValue().toString());
        return m;
    }

    static AttributeValue decode(Map<String, Object> m) {
        AttributeType type = AttributeType.valueOf(JsonUtil.getString(m, "type"));
        String raw = JsonUtil.getString(m, "value");
        Object value;
        switch (type) {
            case NUMBER: value = raw; break; // keep as String; callers cast as needed
            case BINARY: value = raw; break;
            default:     value = raw; // STRING
        }
        return new AttributeValue(type, value);
    }

    static Map<String, Object> encodeAttributeMap(Map<String, AttributeValue> attrs) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Map.Entry<String, AttributeValue> e : attrs.entrySet()) {
            m.put(e.getKey(), encode(e.getValue()));
        }
        return m;
    }

    @SuppressWarnings("unchecked")
    static Map<String, AttributeValue> decodeAttributeMap(Map<String, Object> raw) {
        Map<String, AttributeValue> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            result.put(e.getKey(), decode((Map<String, Object>) e.getValue()));
        }
        return result;
    }
}
