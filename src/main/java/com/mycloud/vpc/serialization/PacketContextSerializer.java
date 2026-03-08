package com.mycloud.vpc.serialization;

import com.mycloud.vpc.data.PacketContext;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes the current state of a {@link PacketContext} to a JSON string.
 *
 * <p>Requirements: 9.10, 9.11
 */
public final class PacketContextSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(PacketContext ctx) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("sourceIp", ctx.getSourceIp());
        map.put("destinationIp", ctx.getDestinationIp());
        map.put("protocol", ctx.getProtocol());
        map.put("sourcePort", ctx.getSourcePort());
        map.put("destinationPort", ctx.getDestinationPort());
        map.put("sourceAttachmentId", ctx.getSourceAttachmentId());
        map.put("action", ctx.getAction() != null ? ctx.getAction().name() : null);
        map.put("rejectionReason", ctx.getRejectionReason());
        return jsonSerializer.serialize(map);
    }
}
