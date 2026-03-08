package com.mycloud.vpc.serialization;

import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.PacketContext;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link PacketContext}.
 *
 * <p>Restores the immutable header fields and the mutable state fields
 * (sourceAttachmentId, action, rejectionReason) that were captured at serialization time.
 *
 * <p>Requirements: 9.10, 9.11
 */
public final class PacketContextParser {

    private final JsonParser jsonParser = new JsonParser();

    public PacketContext parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);

        PacketContext ctx = new PacketContext(
                str(m, "sourceIp"),
                str(m, "destinationIp"),
                str(m, "protocol"),
                intVal(m, "sourcePort"),
                intVal(m, "destinationPort")
        );

        ctx.setSourceAttachmentId((String) m.get("sourceAttachmentId"));

        String actionStr = (String) m.get("action");
        if (actionStr != null) {
            ctx.setAction(FlowAction.valueOf(actionStr));
        }

        ctx.setRejectionReason((String) m.get("rejectionReason"));

        return ctx;
    }

    private static String str(Map<String, Object> m, String key) {
        return (String) m.get(key);
    }

    private static int intVal(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).intValue();
    }
}
