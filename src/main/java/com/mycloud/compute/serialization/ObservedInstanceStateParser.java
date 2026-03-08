package com.mycloud.compute.serialization;

import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into an {@link ObservedInstanceState}.
 */
public final class ObservedInstanceStateParser {

    private final JsonParser jsonParser = new JsonParser();

    public ObservedInstanceState parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);
        return new ObservedInstanceState(
                JsonUtil.str(m, "instanceId"),
                JsonUtil.enumVal(m, "currentPhase", InstanceState.class),
                JsonUtil.str(m, "health"),
                JsonUtil.lng(m, "appliedVersion"),
                JsonUtil.strMap(m, "effectiveAllocations"),
                JsonUtil.str(m, "error"),
                JsonUtil.bool(m, "errorIsTransient"),
                JsonUtil.lng(m, "timestamp")
        );
    }
}
