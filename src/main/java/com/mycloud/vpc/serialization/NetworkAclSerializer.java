package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.NetworkAcl;
import com.mycloud.vpc.intent.NetworkAclRule;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Serializes a {@link NetworkAcl} to a JSON string.
 *
 * <p>Requirements: 6.7, 6.8
 */
public final class NetworkAclSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(NetworkAcl acl) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("networkAclId", acl.networkAclId());
        map.put("virtualNetworkId", acl.virtualNetworkId());
        map.put("ingressRules", serializeRules(acl.ingressRules()));
        map.put("egressRules", serializeRules(acl.egressRules()));
        map.put("isDefault", acl.isDefault());
        map.put("createdAt", acl.createdAt());
        return jsonSerializer.serialize(map);
    }

    private List<Map<String, Object>> serializeRules(List<NetworkAclRule> rules) {
        return rules.stream()
                .map(this::serializeRule)
                .collect(Collectors.toList());
    }

    private Map<String, Object> serializeRule(NetworkAclRule rule) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ruleNumber", rule.ruleNumber());
        m.put("direction", rule.direction().name());
        m.put("protocol", rule.protocol());
        m.put("portRangeStart", rule.portRangeStart());
        m.put("portRangeEnd", rule.portRangeEnd());
        m.put("cidrBlock", rule.cidrBlock().cidr());
        m.put("action", rule.action().name());
        return m;
    }
}
