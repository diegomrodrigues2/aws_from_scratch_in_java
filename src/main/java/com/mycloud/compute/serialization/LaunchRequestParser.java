package com.mycloud.compute.serialization;

import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.web.json.JsonParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parses a JSON string into a {@link LaunchRequest}.
 */
public final class LaunchRequestParser {

    private final JsonParser jsonParser = new JsonParser();
    private final BlockDeviceMappingParser bdmParser = new BlockDeviceMappingParser();

    public LaunchRequest parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);
        return new LaunchRequest(
                JsonUtil.str(m, "requestId"),
                JsonUtil.str(m, "accountId"),
                JsonUtil.str(m, "region"),
                JsonUtil.str(m, "clientToken"),
                JsonUtil.str(m, "instanceTypeId"),
                JsonUtil.str(m, "imageId"),
                JsonUtil.str(m, "subnetId"),
                JsonUtil.strList(m, "securityGroupIds"),
                parseBdms(m),
                JsonUtil.str(m, "userData"),
                JsonUtil.intVal(m, "minCount"),
                JsonUtil.intVal(m, "maxCount"),
                JsonUtil.str(m, "placementGroupId"),
                JsonUtil.str(m, "availabilityZone"),
                JsonUtil.strMap(m, "tags"),
                JsonUtil.lng(m, "createdAt"),
                JsonUtil.str(m, "payloadHash")
        );
    }

    @SuppressWarnings("unchecked")
    private List<BlockDeviceMapping> parseBdms(Map<String, Object> m) {
        List<Object> raw = (List<Object>) m.get("blockDeviceMappings");
        if (raw == null) return new ArrayList<>();
        List<BlockDeviceMapping> result = new ArrayList<>(raw.size());
        for (Object item : raw) {
            result.add(bdmParser.fromMap((Map<String, Object>) item));
        }
        return result;
    }
}
