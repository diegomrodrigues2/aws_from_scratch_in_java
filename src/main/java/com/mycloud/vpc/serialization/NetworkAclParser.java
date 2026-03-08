package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.NetworkAcl;
import com.mycloud.vpc.intent.NetworkAclRule;
import com.mycloud.vpc.intent.RuleAction;
import com.mycloud.vpc.intent.RuleDirection;
import com.mycloud.web.json.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Parses a JSON string into a {@link NetworkAcl}.
 *
 * <p>Requirements: 6.7, 6.8
 */
public final class NetworkAclParser {

    private final JsonParser jsonParser = new JsonParser();

    @SuppressWarnings("unchecked")
    public NetworkAcl parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);

        List<NetworkAclRule> ingressRules = parseRules((List<Object>) m.get("ingressRules"));
        List<NetworkAclRule> egressRules = parseRules((List<Object>) m.get("egressRules"));

        return new NetworkAcl(
                str(m, "networkAclId"),
                str(m, "virtualNetworkId"),
                ingressRules,
                egressRules,
                bool(m, "isDefault"),
                lng(m, "createdAt")
        );
    }

    @SuppressWarnings("unchecked")
    private List<NetworkAclRule> parseRules(List<Object> rawRules) {
        return rawRules.stream()
                .map(r -> parseRule((Map<String, Object>) r))
                .collect(Collectors.toList());
    }

    private NetworkAclRule parseRule(Map<String, Object> m) {
        return new NetworkAclRule(
                intVal(m, "ruleNumber"),
                RuleDirection.valueOf(str(m, "direction")),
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
