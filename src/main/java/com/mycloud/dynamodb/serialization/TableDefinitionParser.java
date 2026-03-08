package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Parses a JSON string into a Table (TableDefinition).
 * Requirements: 1.10, 1.11, 1.12
 */
public class TableDefinitionParser {

    public Table parse(String json) {
        Map<String, Object> m = JsonUtil.parseObject(json);
        return new Table(
                JsonUtil.getString(m, "tableId"),
                JsonUtil.getString(m, "accountId"),
                JsonUtil.getString(m, "region"),
                JsonUtil.getString(m, "tableName"),
                parseKeySchema(JsonUtil.getMap(m, "keySchema")),
                parseThroughput(JsonUtil.getMap(m, "throughput")),
                TableStatus.valueOf(JsonUtil.getString(m, "status")),
                parseLsiList(JsonUtil.getList(m, "localSecondaryIndexes")),
                parseGsiList(JsonUtil.getList(m, "globalSecondaryIndexes")),
                m.get("streamSpec") == null ? null : parseStreamSpec(JsonUtil.getMap(m, "streamSpec")),
                JsonUtil.getLong(m, "createdAt")
        );
    }

    private KeySchema parseKeySchema(Map<String, Object> m) {
        AttributeDefinition pk = parseAttrDef(JsonUtil.getMap(m, "partitionKey"));
        Object skRaw = m.get("sortKey");
        AttributeDefinition sk = skRaw == null ? null : parseAttrDef(JsonUtil.getMap(m, "sortKey"));
        return new KeySchema(pk, sk);
    }

    private AttributeDefinition parseAttrDef(Map<String, Object> m) {
        return new AttributeDefinition(
                JsonUtil.getString(m, "attributeName"),
                AttributeType.valueOf(JsonUtil.getString(m, "attributeType"))
        );
    }

    private ProvisionedThroughput parseThroughput(Map<String, Object> m) {
        return new ProvisionedThroughput(
                JsonUtil.getLong(m, "readCapacityUnits"),
                JsonUtil.getLong(m, "writeCapacityUnits")
        );
    }

    @SuppressWarnings("unchecked")
    private List<LSIDefinition> parseLsiList(List<Object> list) {
        List<LSIDefinition> result = new ArrayList<>();
        if (list == null) return result;
        for (Object item : list) {
            Map<String, Object> m = (Map<String, Object>) item;
            List<Object> nka = JsonUtil.getList(m, "nonKeyAttributes");
            List<String> nonKeyAttrs = new ArrayList<>();
            if (nka != null) for (Object o : nka) nonKeyAttrs.add(o.toString());
            result.add(new LSIDefinition(
                    JsonUtil.getString(m, "indexName"),
                    parseAttrDef(JsonUtil.getMap(m, "sortKey")),
                    ProjectionType.valueOf(JsonUtil.getString(m, "projectionType")),
                    nonKeyAttrs
            ));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private List<GSIDefinition> parseGsiList(List<Object> list) {
        List<GSIDefinition> result = new ArrayList<>();
        if (list == null) return result;
        for (Object item : list) {
            Map<String, Object> m = (Map<String, Object>) item;
            Object skRaw = m.get("sortKey");
            AttributeDefinition sk = skRaw == null ? null : parseAttrDef(JsonUtil.getMap(m, "sortKey"));
            List<Object> nka = JsonUtil.getList(m, "nonKeyAttributes");
            List<String> nonKeyAttrs = new ArrayList<>();
            if (nka != null) for (Object o : nka) nonKeyAttrs.add(o.toString());
            result.add(new GSIDefinition(
                    JsonUtil.getString(m, "indexName"),
                    parseAttrDef(JsonUtil.getMap(m, "partitionKey")),
                    sk,
                    ProjectionType.valueOf(JsonUtil.getString(m, "projectionType")),
                    nonKeyAttrs,
                    parseThroughput(JsonUtil.getMap(m, "throughput"))
            ));
        }
        return result;
    }

    private StreamSpecification parseStreamSpec(Map<String, Object> m) {
        boolean enabled = JsonUtil.getBoolean(m, "streamEnabled");
        Object svt = m.get("streamViewType");
        StreamViewType viewType = svt == null ? null : StreamViewType.valueOf(svt.toString());
        return new StreamSpecification(enabled, viewType);
    }
}
