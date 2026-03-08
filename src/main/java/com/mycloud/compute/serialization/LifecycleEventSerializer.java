package com.mycloud.compute.serialization;

import com.mycloud.compute.lifecycle.LifecycleEvent;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a {@link LifecycleEvent} to a JSON string.
 */
public final class LifecycleEventSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(LifecycleEvent event) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("eventId", event.eventId());
        map.put("instanceId", event.instanceId());
        map.put("previousState", event.previousState().name());
        map.put("newState", event.newState().name());
        map.put("timestamp", event.timestamp());
        map.put("reason", event.reason());
        return jsonSerializer.serialize(map);
    }
}
