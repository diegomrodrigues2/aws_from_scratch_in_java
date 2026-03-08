package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.Subnet;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a {@link Subnet} to a JSON string.
 *
 * <p>Requirements: 2.9, 2.10
 */
public final class SubnetSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(Subnet subnet) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("subnetId", subnet.subnetId());
        map.put("virtualNetworkId", subnet.virtualNetworkId());
        map.put("cidrBlock", subnet.cidrBlock().cidr());
        map.put("availabilityZone", subnet.availabilityZone());
        map.put("routeDomainId", subnet.routeDomainId());
        map.put("networkAclId", subnet.networkAclId());
        map.put("createdAt", subnet.createdAt());
        return jsonSerializer.serialize(map);
    }
}
