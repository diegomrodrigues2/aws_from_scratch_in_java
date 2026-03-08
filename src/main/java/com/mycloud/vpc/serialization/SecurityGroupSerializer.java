package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.SecurityGroup;
import com.mycloud.vpc.intent.SecurityGroupRule;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Serializes a {@link SecurityGroup} to a JSON string.
 *
 * <p>Requirements: 5.8, 5.9
 */
public final class SecurityGroupSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(SecurityGroup sg) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("securityGroupId", sg.securityGroupId());
        map.put("virtualNetworkId", sg.virtualNetworkId());
        map.put("groupName", sg.groupName());
        map.put("description", sg.description());
        map.put("ingressRules", serializeRules(sg.ingressRules()));
        map.put("egressRules", serializeRules(sg.egressRules()));
        map.put("isDefault", sg.isDefault());
        map.put("createdAt", sg.createdAt());
        return jsonSerializer.serialize(map);
    }

    private List<Map<String, Object>> serializeRules(List<SecurityGroupRule> rules) {
        return rules.stream()
                .map(this::serializeRule)
                .collect(Collectors.toList());
    }

    private Map<String, Object> serializeRule(SecurityGroupRule rule) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ruleId", rule.ruleId());
        m.put("protocol", rule.protocol());
        m.put("portRangeStart", rule.portRangeStart());
        m.put("portRangeEnd", rule.portRangeEnd());
        m.put("cidrBlock", rule.cidrBlock().cidr());
        m.put("action", rule.action().name());
        return m;
    }
}
