package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializes a Table (TableDefinition) to JSON.
 * Requirements: 1.10, 1.11, 1.12
 */
public class TableDefinitionSerializer {

    public String serialize(Table table) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tableId", table.getTableId());
        m.put("accountId", table.getAccountId());
        m.put("region", table.getRegion());
        m.put("tableName", table.getTableName());
        m.put("keySchema", encodeKeySchema(table.getKeySchema()));
        m.put("throughput", encodeThroughput(table.getThroughput()));
        m.put("status", table.getStatus().name());
        m.put("localSecondaryIndexes", encodeLsiList(table.getLocalSecondaryIndexes()));
        m.put("globalSecondaryIndexes", encodeGsiList(table.getGlobalSecondaryIndexes()));
        m.put("streamSpec", table.getStreamSpec() == null ? null : encodeStreamSpec(table.getStreamSpec()));
        m.put("createdAt", table.getCreatedAt());
        return JsonUtil.toJson(m);
    }

    private Map<String, Object> encodeKeySchema(KeySchema ks) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("partitionKey", encodeAttrDef(ks.getPartitionKey()));
        m.put("sortKey", ks.getSortKey() == null ? null : encodeAttrDef(ks.getSortKey()));
        return m;
    }

    private Map<String, Object> encodeAttrDef(AttributeDefinition ad) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("attributeName", ad.getAttributeName());
        m.put("attributeType", ad.getAttributeType().name());
        return m;
    }

    private Map<String, Object> encodeThroughput(ProvisionedThroughput pt) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("readCapacityUnits", pt.getReadCapacityUnits());
        m.put("writeCapacityUnits", pt.getWriteCapacityUnits());
        return m;
    }

    private List<Object> encodeLsiList(List<LSIDefinition> lsis) {
        List<Object> list = new ArrayList<>();
        for (LSIDefinition lsi : lsis) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("indexName", lsi.getIndexName());
            m.put("sortKey", encodeAttrDef(lsi.getSortKey()));
            m.put("projectionType", lsi.getProjectionType().name());
            m.put("nonKeyAttributes", new ArrayList<>(lsi.getNonKeyAttributes()));
            list.add(m);
        }
        return list;
    }

    private List<Object> encodeGsiList(List<GSIDefinition> gsis) {
        List<Object> list = new ArrayList<>();
        for (GSIDefinition gsi : gsis) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("indexName", gsi.getIndexName());
            m.put("partitionKey", encodeAttrDef(gsi.getPartitionKey()));
            m.put("sortKey", gsi.getSortKey() == null ? null : encodeAttrDef(gsi.getSortKey()));
            m.put("projectionType", gsi.getProjectionType().name());
            m.put("nonKeyAttributes", new ArrayList<>(gsi.getNonKeyAttributes()));
            m.put("throughput", encodeThroughput(gsi.getThroughput()));
            list.add(m);
        }
        return list;
    }

    private Map<String, Object> encodeStreamSpec(StreamSpecification ss) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("streamEnabled", ss.isStreamEnabled());
        m.put("streamViewType", ss.getStreamViewType() == null ? null : ss.getStreamViewType().name());
        return m;
    }
}
