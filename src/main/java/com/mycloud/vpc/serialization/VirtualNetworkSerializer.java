package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a {@link VirtualNetwork} to a JSON string.
 *
 * <p>Requirements: 1.10, 1.11
 */
public final class VirtualNetworkSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(VirtualNetwork vn) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("virtualNetworkId", vn.virtualNetworkId());
        map.put("accountId", vn.accountId());
        map.put("vni", vn.vni());
        map.put("cidrBlock", vn.cidrBlock().cidr());
        map.put("defaultRouteDomainId", vn.defaultRouteDomainId());
        map.put("defaultSecurityGroupId", vn.defaultSecurityGroupId());
        map.put("defaultNetworkAclId", vn.defaultNetworkAclId());
        map.put("region", vn.region());
        map.put("createdAt", vn.createdAt());
        return jsonSerializer.serialize(map);
    }
}
