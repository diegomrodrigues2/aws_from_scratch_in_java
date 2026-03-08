package com.mycloud.compute.serialization;

import com.mycloud.compute.metering.UsageRecord;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a {@link UsageRecord} to a JSON string.
 */
public final class UsageRecordSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(UsageRecord record) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("recordId", record.recordId());
        map.put("instanceId", record.instanceId());
        map.put("resourceType", record.resourceType().name());
        map.put("accountId", record.accountId());
        map.put("startTimestamp", record.startTimestamp());
        map.put("endTimestamp", record.endTimestamp());
        map.put("quantity", record.quantity());
        map.put("unit", record.unit());
        map.put("metadata", record.metadata());
        return jsonSerializer.serialize(map);
    }
}
