package com.mycloud.compute.serialization;

import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.web.json.JsonSerializer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializes a {@link LaunchRequest} to a JSON string.
 */
public final class LaunchRequestSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();
    private final BlockDeviceMappingSerializer bdmSerializer = new BlockDeviceMappingSerializer();

    public String serialize(LaunchRequest request) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("requestId", request.requestId());
        map.put("accountId", request.accountId());
        map.put("region", request.region());
        map.put("clientToken", request.clientToken());
        map.put("instanceTypeId", request.instanceTypeId());
        map.put("imageId", request.imageId());
        map.put("subnetId", request.subnetId());
        map.put("securityGroupIds", request.securityGroupIds());
        map.put("blockDeviceMappings", serializeBdms(request.blockDeviceMappings()));
        map.put("userData", request.userData());
        map.put("minCount", request.minCount());
        map.put("maxCount", request.maxCount());
        map.put("placementGroupId", request.placementGroupId());
        map.put("availabilityZone", request.availabilityZone());
        map.put("tags", request.tags());
        map.put("createdAt", request.createdAt());
        map.put("payloadHash", request.payloadHash());
        return jsonSerializer.serialize(map);
    }

    private List<Map<String, Object>> serializeBdms(List<BlockDeviceMapping> bdms) {
        List<Map<String, Object>> result = new ArrayList<>();
        for (BlockDeviceMapping bdm : bdms) {
            result.add(bdmSerializer.toMap(bdm));
        }
        return result;
    }
}
