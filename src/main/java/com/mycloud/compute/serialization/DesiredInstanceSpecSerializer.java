package com.mycloud.compute.serialization;

import com.mycloud.compute.agent.DesiredInstanceSpec;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a {@link DesiredInstanceSpec} to a JSON string.
 */
public final class DesiredInstanceSpecSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();
    private final MetadataProfileSerializer metadataSerializer = new MetadataProfileSerializer();

    public String serialize(DesiredInstanceSpec spec) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("instanceId", spec.instanceId());
        map.put("version", spec.version());
        map.put("vCPUs", spec.vCPUs());
        map.put("memoryMB", spec.memoryMB());
        map.put("imageRef", spec.imageRef());
        map.put("volumes", spec.volumes());
        map.put("enis", spec.enis());
        map.put("metadataProfile", metadataSerializer.toMap(spec.metadataProfile()));
        map.put("desiredState", spec.desiredState().name());
        map.put("bootParams", spec.bootParams());
        return jsonSerializer.serialize(map);
    }
}
