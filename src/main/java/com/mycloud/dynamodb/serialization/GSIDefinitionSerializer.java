package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.GSIDefinition;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a GSIDefinition to JSON.
 * Requirements: 11.10, 11.11, 11.12
 */
public class GSIDefinitionSerializer {

    public String serialize(GSIDefinition gsi) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("indexName", gsi.getIndexName());
        m.put("partitionKey", encodeAttrDef(gsi.getPartitionKey()));
        m.put("sortKey", gsi.getSortKey() == null ? null : encodeAttrDef(gsi.getSortKey()));
        m.put("projectionType", gsi.getProjectionType().name());
        m.put("nonKeyAttributes", new ArrayList<>(gsi.getNonKeyAttributes()));
        Map<String, Object> tp = new LinkedHashMap<>();
        tp.put("readCapacityUnits", gsi.getThroughput().getReadCapacityUnits());
        tp.put("writeCapacityUnits", gsi.getThroughput().getWriteCapacityUnits());
        m.put("throughput", tp);
        return JsonUtil.toJson(m);
    }

    private Map<String, Object> encodeAttrDef(AttributeDefinition ad) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("attributeName", ad.getAttributeName());
        m.put("attributeType", ad.getAttributeType().name());
        return m;
    }
}
