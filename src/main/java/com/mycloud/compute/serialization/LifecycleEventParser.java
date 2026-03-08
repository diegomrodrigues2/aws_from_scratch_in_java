package com.mycloud.compute.serialization;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link LifecycleEvent}.
 */
public final class LifecycleEventParser {

    private final JsonParser jsonParser = new JsonParser();

    public LifecycleEvent parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);
        return new LifecycleEvent(
                JsonUtil.str(m, "eventId"),
                JsonUtil.str(m, "instanceId"),
                JsonUtil.enumVal(m, "previousState", InstanceState.class),
                JsonUtil.enumVal(m, "newState", InstanceState.class),
                JsonUtil.lng(m, "timestamp"),
                JsonUtil.str(m, "reason")
        );
    }
}
