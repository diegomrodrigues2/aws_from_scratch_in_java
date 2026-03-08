package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.RuleAction;
import com.mycloud.vpc.intent.SecurityGroup;
import com.mycloud.vpc.intent.SecurityGroupRule;
import com.mycloud.web.json.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Parses a JSON string into a {@link SecurityGroup}.
 *
 * <p>Requirements: 5.8, 5.9
 */
public final class SecurityGroupParser {

    private final JsonParser jsonParser = new JsonParser();

    @SuppressWarnings("unchecked")
    public SecurityGroup parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);

        List<SecurityGroupRule> ingressRules = parseRules((List<Object>) m.get("ingressRules"));
        List<SecurityGroupRule> egressRules = parseRules((List<Object>) m.get("egressRules"));

        return new SecurityGroup(
                str(m, "securityGroupId"),
                str(m, "virtualNetworkId"),
                str(m, "groupName"),
                str(m, "description"),
                ingressRules,
                egressRules,
                bool(m, "isDefault"),
                lng(m, "createdAt")
        );
    }

    @SuppressWarnings("unchecked")
    private List<SecurityGroupRule> parseRules(List<Object> rawRules) {
        return rawRules.stream()
                .map(r -> parseRule((Map<String, Object>) r))
                .collect(Collectors.toList());
    }

    private SecurityGroupRule parseRule(Map<String, Object> m) {
        return new SecurityGroupRule(
                str(m, "ruleId"),
                str(m, "protocol"),
                intVal(m, "portRangeStart"),
                intVal(m, "portRangeEnd"),
                CidrBlock.parse(str(m, "cidrBlock")),
                RuleAction.valueOf(str(m, "action"))
        );
    }

    private static String str(Map<String, Object> m, String key) {
        return (String) m.get(key);
    }

    private static boolean bool(Map<String, Object> m, String key) {
        return (Boolean) m.get(key);
    }

    private static int intVal(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).intValue();
    }

    private static long lng(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).longValue();
    }
}
