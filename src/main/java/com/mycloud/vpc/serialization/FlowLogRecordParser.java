package com.mycloud.vpc.serialization;

import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link FlowLogRecord}.
 *
 * <p>Requirements: 11.5, 11.6
 */
public final class FlowLogRecordParser {

    private final JsonParser jsonParser = new JsonParser();

    @SuppressWarnings("unchecked")
    public FlowLogRecord parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);

        Map<String, Object> ncMap = (Map<String, Object>) m.get("networkContext");
        NetworkContext networkContext = new NetworkContext(
                intVal(ncMap, "vni"),
                str(ncMap, "attachmentId")
        );

        return new FlowLogRecord(
                networkContext,
                str(m, "sourceIp"),
                str(m, "destinationIp"),
                str(m, "protocol"),
                intVal(m, "sourcePort"),
                intVal(m, "destinationPort"),
                FlowAction.valueOf(str(m, "action")),
                lng(m, "packetCount"),
                lng(m, "byteCount"),
                lng(m, "timestamp")
        );
    }

    private static String str(Map<String, Object> m, String key) {
        return (String) m.get(key);
    }

    private static int intVal(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).intValue();
    }

    private static long lng(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).longValue();
    }
}
