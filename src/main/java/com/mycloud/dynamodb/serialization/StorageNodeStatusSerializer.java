package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.StorageNodeStatus;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a StorageNodeStatus to JSON.
 * Requirements: 6.11, 6.12, 6.13
 */
public class StorageNodeStatusSerializer {

    public String serialize(StorageNodeStatus status) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nodeId", status.getNodeId());
        m.put("availabilityZone", status.getAvailabilityZone());
        m.put("health", status.getHealth().name());
        m.put("diskUsageBytes", status.getDiskUsageBytes());
        m.put("walSizeBytes", status.getWalSizeBytes());
        m.put("lastCheckpointLSN", status.getLastCheckpointLSN());
        m.put("uptimeMs", status.getUptimeMs());
        return JsonUtil.toJson(m);
    }
}
