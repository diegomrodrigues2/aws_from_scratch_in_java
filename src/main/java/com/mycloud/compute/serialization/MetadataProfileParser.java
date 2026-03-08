package com.mycloud.compute.serialization;

import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link MetadataProfile}.
 */
public final class MetadataProfileParser {

    private final JsonParser jsonParser = new JsonParser();

    public MetadataProfile parse(String json) {
        return fromMap(jsonParser.parseObject(json));
    }

    /** Builds a {@link MetadataProfile} from an already-parsed map. */
    MetadataProfile fromMap(Map<String, Object> m) {
        return new MetadataProfile(
                JsonUtil.str(m, "instanceId"),
                JsonUtil.str(m, "instanceType"),
                JsonUtil.str(m, "availabilityZone"),
                JsonUtil.str(m, "region"),
                JsonUtil.str(m, "privateIpAddress"),
                JsonUtil.str(m, "publicIpAddress"),
                JsonUtil.str(m, "macAddress"),
                JsonUtil.strList(m, "securityGroups"),
                JsonUtil.str(m, "iamRole"),
                JsonUtil.str(m, "userData"),
                JsonUtil.lng(m, "version")
        );
    }
}
