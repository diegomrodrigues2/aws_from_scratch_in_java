package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.Partition;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializes a list of Partitions (the PartitionMap) to JSON.
 * Requirements: 3.8, 3.9, 3.10
 */
public class PartitionMapSerializer {

    public String serialize(List<Partition> partitions) {
        List<Object> list = new ArrayList<>();
        for (Partition p : partitions) {
            list.add(encodePartition(p));
        }
        return JsonUtil.toJson(list);
    }

    private Map<String, Object> encodePartition(Partition p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("partitionId", p.getPartitionId());
        m.put("tableId", p.getTableId());
        Map<String, Object> kr = new LinkedHashMap<>();
        kr.put("startHash", p.getKeyRange().getStartHash());
        kr.put("endHash", p.getKeyRange().getEndHash());
        m.put("keyRange", kr);
        m.put("replicationGroupId", p.getReplicationGroupId());
        m.put("status", p.getStatus().name());
        m.put("sizeBytes", p.getSizeBytes());
        m.put("consumedRCU", p.getConsumedRCU());
        m.put("consumedWCU", p.getConsumedWCU());
        return m;
    }
}
