package com.mycloud.compute.serialization;

import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes an {@link ObservedInstanceState} to a JSON string.
 */
public final class ObservedInstanceStateSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(ObservedInstanceState state) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("instanceId", state.instanceId());
        map.put("currentPhase", state.currentPhase().name());
        map.put("health", state.health());
        map.put("appliedVersion", state.appliedVersion());
        map.put("effectiveAllocations", state.effectiveAllocations());
        map.put("error", state.error());
        map.put("errorIsTransient", state.errorIsTransient());
        map.put("timestamp", state.timestamp());
        return jsonSerializer.serialize(map);
    }
}
