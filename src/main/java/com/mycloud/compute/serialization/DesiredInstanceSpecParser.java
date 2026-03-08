package com.mycloud.compute.serialization;

import com.mycloud.compute.agent.DesiredInstanceSpec;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link DesiredInstanceSpec}.
 */
public final class DesiredInstanceSpecParser {

    private final JsonParser jsonParser = new JsonParser();
    private final MetadataProfileParser metadataParser = new MetadataProfileParser();

    public DesiredInstanceSpec parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);
        return new DesiredInstanceSpec(
                JsonUtil.str(m, "instanceId"),
                JsonUtil.lng(m, "version"),
                JsonUtil.intVal(m, "vCPUs"),
                JsonUtil.lng(m, "memoryMB"),
                JsonUtil.str(m, "imageRef"),
                JsonUtil.strList(m, "volumes"),
                JsonUtil.strList(m, "enis"),
                parseMetadataProfile(m),
                JsonUtil.enumVal(m, "desiredState", InstanceState.class),
                JsonUtil.strMap(m, "bootParams")
        );
    }

    @SuppressWarnings("unchecked")
    private com.mycloud.compute.metadata.MetadataProfile parseMetadataProfile(Map<String, Object> m) {
        Map<String, Object> profileMap = (Map<String, Object>) m.get("metadataProfile");
        if (profileMap == null) return null;
        return metadataParser.fromMap(profileMap);
    }
}
