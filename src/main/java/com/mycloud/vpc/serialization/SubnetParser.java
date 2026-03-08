package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.Subnet;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link Subnet}.
 *
 * <p>Requirements: 2.9, 2.10
 */
public final class SubnetParser {

    private final JsonParser jsonParser = new JsonParser();

    public Subnet parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);
        return new Subnet(
                str(m, "subnetId"),
                str(m, "virtualNetworkId"),
                CidrBlock.parse(str(m, "cidrBlock")),
                str(m, "availabilityZone"),
                str(m, "routeDomainId"),
                str(m, "networkAclId"),
                lng(m, "createdAt")
        );
    }

    private static String str(Map<String, Object> m, String key) {
        return (String) m.get(key);
    }

    private static long lng(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).longValue();
    }
}
