package com.mycloud.compute.serialization;

import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a {@link MetadataProfile} to a JSON string.
 */
public final class MetadataProfileSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(MetadataProfile profile) {
        return jsonSerializer.serialize(toMap(profile));
    }

    /** Builds a map representation suitable for embedding in a parent map. */
    Map<String, Object> toMap(MetadataProfile profile) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("instanceId", profile.instanceId());
        map.put("instanceType", profile.instanceType());
        map.put("availabilityZone", profile.availabilityZone());
        map.put("region", profile.region());
        map.put("privateIpAddress", profile.privateIpAddress());
        map.put("publicIpAddress", profile.publicIpAddress());
        map.put("macAddress", profile.macAddress());
        map.put("securityGroups", profile.securityGroups());
        map.put("iamRole", profile.iamRole());
        map.put("userData", profile.userData());
        map.put("version", profile.version());
        return map;
    }
}
