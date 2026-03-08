package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.KeyRange;
import com.mycloud.dynamodb.model.Partition;
import com.mycloud.dynamodb.model.PartitionStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parses a JSON string into a list of Partitions (the PartitionMap).
 * Requirements: 3.8, 3.9, 3.10
 */
public class PartitionMapParser {

    @SuppressWarnings("unchecked")
    public List<Partition> parse(String json) {
        List<Object> list = (List<Object>) JsonUtil.parse(json);
        List<Partition> result = new ArrayList<>();
        for (Object item : list) {
            Map<String, Object> m = (Map<String, Object>) item;
            Map<String, Object> kr = JsonUtil.getMap(m, "keyRange");
            result.add(new Partition(
                    JsonUtil.getString(m, "partitionId"),
                    JsonUtil.getString(m, "tableId"),
                    new KeyRange(JsonUtil.getLong(kr, "startHash"), JsonUtil.getLong(kr, "endHash")),
                    JsonUtil.getString(m, "replicationGroupId"),
                    PartitionStatus.valueOf(JsonUtil.getString(m, "status")),
                    JsonUtil.getLong(m, "sizeBytes"),
                    JsonUtil.getLong(m, "consumedRCU"),
                    JsonUtil.getLong(m, "consumedWCU")
            ));
        }
        return result;
    }
}
