package com.mycloud.vpc.serialization;

import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a {@link FlowLogRecord} to a JSON string.
 *
 * <p>Requirements: 11.5, 11.6
 */
public final class FlowLogRecordSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(FlowLogRecord record) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("networkContext", serializeNetworkContext(record.networkContext()));
        map.put("sourceIp", record.sourceIp());
        map.put("destinationIp", record.destinationIp());
        map.put("protocol", record.protocol());
        map.put("sourcePort", record.sourcePort());
        map.put("destinationPort", record.destinationPort());
        map.put("action", record.action().name());
        map.put("packetCount", record.packetCount());
        map.put("byteCount", record.byteCount());
        map.put("timestamp", record.timestamp());
        return jsonSerializer.serialize(map);
    }

    private Map<String, Object> serializeNetworkContext(NetworkContext nc) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("vni", nc.vni());
        m.put("attachmentId", nc.attachmentId());
        return m;
    }
}
