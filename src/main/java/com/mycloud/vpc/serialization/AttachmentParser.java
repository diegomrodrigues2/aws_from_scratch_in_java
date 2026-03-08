package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.Attachment;
import com.mycloud.web.json.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Parses a JSON string into an {@link Attachment}.
 *
 * <p>Requirements: 3.10, 3.11
 */
public final class AttachmentParser {

    private final JsonParser jsonParser = new JsonParser();

    @SuppressWarnings("unchecked")
    public Attachment parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);

        List<Object> rawIds = (List<Object>) m.get("securityGroupIds");
        List<String> securityGroupIds = rawIds.stream()
                .map(o -> (String) o)
                .collect(Collectors.toList());

        return new Attachment(
                str(m, "attachmentId"),
                str(m, "subnetId"),
                str(m, "virtualNetworkId"),
                str(m, "availabilityZone"),
                str(m, "privateIpAddress"),
                str(m, "macAddress"),
                securityGroupIds,
                bool(m, "isPrimary"),
                (String) m.get("workloadId"),
                lng(m, "createdAt")
        );
    }

    private static String str(Map<String, Object> m, String key) {
        return (String) m.get(key);
    }

    private static boolean bool(Map<String, Object> m, String key) {
        return (Boolean) m.get(key);
    }

    private static long lng(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).longValue();
    }
}
