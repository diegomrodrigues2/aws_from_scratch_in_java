package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link VirtualNetwork}.
 *
 * <p>Requirements: 1.10, 1.11
 */
public final class VirtualNetworkParser {

    private final JsonParser jsonParser = new JsonParser();

    public VirtualNetwork parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);
        return new VirtualNetwork(
                str(m, "virtualNetworkId"),
                str(m, "accountId"),
                intVal(m, "vni"),
                CidrBlock.parse(str(m, "cidrBlock")),
                str(m, "defaultRouteDomainId"),
                str(m, "defaultSecurityGroupId"),
                str(m, "defaultNetworkAclId"),
                str(m, "region"),
                lng(m, "createdAt")
        );
    }

    private static String str(Map<String, Object> m, String key) {
        return (String) m.get(key);
    }

    private static int intVal(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).intValue();
    }

    private static long lng(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).longValue();
    }
}
