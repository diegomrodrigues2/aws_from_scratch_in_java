package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.StorageNodeStatus;

import java.util.Map;

/**
 * Parses a JSON string into a StorageNodeStatus.
 * Requirements: 6.11, 6.12, 6.13
 */
public class StorageNodeStatusParser {

    public StorageNodeStatus parse(String json) {
        Map<String, Object> m = JsonUtil.parseObject(json);
        return new StorageNodeStatus(
                JsonUtil.getString(m, "nodeId"),
                JsonUtil.getString(m, "availabilityZone"),
                NodeHealth.valueOf(JsonUtil.getString(m, "health")),
                JsonUtil.getLong(m, "diskUsageBytes"),
                JsonUtil.getLong(m, "walSizeBytes"),
                JsonUtil.getLong(m, "lastCheckpointLSN"),
                JsonUtil.getLong(m, "uptimeMs")
        );
    }
}
