package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.EventType;
import com.mycloud.dynamodb.model.StreamRecord;

import java.util.Map;

/**
 * Parses a JSON string into a StreamRecord.
 * Requirements: 12.10, 12.11, 12.12
 */
public class StreamRecordParser {

    public StreamRecord parse(String json) {
        Map<String, Object> m = JsonUtil.parseObject(json);
        Map<String, Object> keysRaw = JsonUtil.getMap(m, "keys");
        Map<String, Object> oldRaw = JsonUtil.getMap(m, "oldImage");
        Map<String, Object> newRaw = JsonUtil.getMap(m, "newImage");
        Map<String, AttributeValue> keys = AttributeValueCodec.decodeAttributeMap(keysRaw);
        Map<String, AttributeValue> oldImage = oldRaw == null
                ? null : AttributeValueCodec.decodeAttributeMap(oldRaw);
        Map<String, AttributeValue> newImage = newRaw == null
                ? null : AttributeValueCodec.decodeAttributeMap(newRaw);
        return new StreamRecord(
                JsonUtil.getString(m, "sequenceNumber"),
                EventType.valueOf(JsonUtil.getString(m, "eventType")),
                keys,
                oldImage,
                newImage,
                JsonUtil.getLong(m, "timestamp")
        );
    }
}
