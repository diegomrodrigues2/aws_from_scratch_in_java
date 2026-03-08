package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.StreamRecord;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a StreamRecord to JSON.
 * Requirements: 12.10, 12.11, 12.12
 */
public class StreamRecordSerializer {

    public String serialize(StreamRecord record) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("sequenceNumber", record.getSequenceNumber());
        m.put("eventType", record.getEventType().name());
        m.put("keys", AttributeValueCodec.encodeAttributeMap(record.getKeys()));
        m.put("oldImage", record.getOldImage() == null
                ? null : AttributeValueCodec.encodeAttributeMap(record.getOldImage()));
        m.put("newImage", record.getNewImage() == null
                ? null : AttributeValueCodec.encodeAttributeMap(record.getNewImage()));
        m.put("timestamp", record.getTimestamp());
        return JsonUtil.toJson(m);
    }
}
