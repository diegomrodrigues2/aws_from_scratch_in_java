package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parses a JSON string into a GSIDefinition.
 * Requirements: 11.10, 11.11, 11.12
 */
public class GSIDefinitionParser {

    public GSIDefinition parse(String json) {
        Map<String, Object> m = JsonUtil.parseObject(json);
        Object skRaw = m.get("sortKey");
        AttributeDefinition sk = skRaw == null ? null : parseAttrDef(JsonUtil.getMap(m, "sortKey"));
        List<Object> nka = JsonUtil.getList(m, "nonKeyAttributes");
        List<String> nonKeyAttrs = new ArrayList<>();
        if (nka != null) for (Object o : nka) nonKeyAttrs.add(o.toString());
        Map<String, Object> tp = JsonUtil.getMap(m, "throughput");
        return new GSIDefinition(
                JsonUtil.getString(m, "indexName"),
                parseAttrDef(JsonUtil.getMap(m, "partitionKey")),
                sk,
                ProjectionType.valueOf(JsonUtil.getString(m, "projectionType")),
                nonKeyAttrs,
                new ProvisionedThroughput(
                        JsonUtil.getLong(tp, "readCapacityUnits"),
                        JsonUtil.getLong(tp, "writeCapacityUnits")
                )
        );
    }

    private AttributeDefinition parseAttrDef(Map<String, Object> m) {
        return new AttributeDefinition(
                JsonUtil.getString(m, "attributeName"),
                AttributeType.valueOf(JsonUtil.getString(m, "attributeType"))
        );
    }
}
