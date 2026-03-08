package com.mycloud.web.handlers;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.DeleteItemRequest;
import com.mycloud.dynamodb.api.GetItemRequest;
import com.mycloud.dynamodb.api.GetItemResult;
import com.mycloud.dynamodb.api.PutItemRequest;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.api.TableDescription;
import com.mycloud.dynamodb.index.IndexManager;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.ProjectionType;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import com.mycloud.dynamodb.model.StreamSpecification;
import com.mycloud.dynamodb.model.StreamViewType;
import com.mycloud.dynamodb.operation.ItemOperationService;
import com.mycloud.dynamodb.repository.TableRepository;
import com.mycloud.dynamodb.storage.StorageNodeInfo;
import com.mycloud.dynamodb.storage.StorageNodeManagerFacade;
import com.mycloud.dynamodb.table.TableManager;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.NotFoundException;
import com.mycloud.web.ValidationException;
import com.mycloud.web.WebException;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpExchange;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Collectors;

/**
 * Handler HTTP para operações DynamoDB em /api/dynamodb/*.
 *
 * Rotas suportadas:
 *   GET    /api/dynamodb/tables                → listTables
 *   POST   /api/dynamodb/tables                → createTable
 *   GET    /api/dynamodb/tables/describe?name=  → describeTable
 *   DELETE /api/dynamodb/tables?name=           → deleteTable
 *   POST   /api/dynamodb/items/put             → putItem
 *   POST   /api/dynamodb/items/get             → getItem
 *   POST   /api/dynamodb/items/delete          → deleteItem
 *   POST   /api/dynamodb/items/query           → query
 *   GET    /api/dynamodb/storage-nodes         → listStorageNodes
 *   GET    /api/dynamodb/storage-nodes/status?nodeId= → storageNodeStatus
 */
public final class DynamoDBHandler extends HandlerTemplate {

    private static final Logger LOGGER = Logger.getLogger(DynamoDBHandler.class.getName());
    private static final String DEFAULT_ACCOUNT = "system";
    private static final String DEFAULT_REGION = "us-east-1";

    private final TableManager tableManager;
    private final TableRepository tableRepository;
    private final ItemOperationService itemOperationService;
    private final IndexManager indexManager;
    private final StorageNodeManagerFacade storageNodeManager; // nullable
    private final JsonParser jsonParser;

    public DynamoDBHandler(TableManager tableManager,
                           TableRepository tableRepository,
                           ItemOperationService itemOperationService,
                           IndexManager indexManager,
                           StorageNodeManagerFacade storageNodeManager) {
        this.tableManager = tableManager;
        this.tableRepository = tableRepository;
        this.itemOperationService = itemOperationService;
        this.indexManager = indexManager;
        this.storageNodeManager = storageNodeManager;
        this.jsonParser = new JsonParser();
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET", "POST", "DELETE");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // validation done per-route in execute
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        String method = exchange.getRequestMethod().toUpperCase();
        String resource = params.getOrDefault("path[2]", "");
        String sub = params.getOrDefault("path[3]", "");

        try {
            return switch (resource) {
                case "tables" -> handleTables(method, sub, params, exchange);
                case "items" -> handleItems(method, sub, exchange);
                case "storage-nodes" -> handleStorageNodes(method, sub, params);
                default -> throw new WebException("InvalidResource", "Unknown resource: " + resource);
            };
        } catch (com.mycloud.dynamodb.exception.ResourceNotFoundException e) {
            throw new NotFoundException("ResourceNotFound", e.getMessage());
        } catch (com.mycloud.dynamodb.exception.TableAlreadyExistsException e) {
            throw new WebException("TableAlreadyExists", e.getMessage());
        } catch (com.mycloud.dynamodb.exception.ValidationException e) {
            throw new ValidationException(e.getMessage());
        } catch (com.mycloud.dynamodb.exception.ConditionalCheckFailedException e) {
            throw new WebException("ConditionalCheckFailed", e.getMessage());
        } catch (IllegalArgumentException e) {
            throw new ValidationException(e.getMessage());
        } catch (IllegalStateException e) {
            throw new WebException("InvalidState", e.getMessage());
        }
    }

    // =========================================================================
    // Tables
    // =========================================================================

    private Object handleTables(String method, String sub, Map<String, String> params,
                                HttpExchange exchange) throws Exception {
        return switch (method + ":" + sub) {
            case "GET:" -> listTables(params);
            case "GET:describe" -> describeTable(params);
            case "POST:" -> createTable(exchange);
            case "DELETE:" -> deleteTable(params);
            default -> throw new WebException("InvalidAction", "Unknown table action: " + method + " " + sub);
        };
    }

    private Object listTables(Map<String, String> params) {
        String accountId = params.getOrDefault("accountId", DEFAULT_ACCOUNT);
        String region = params.getOrDefault("region", DEFAULT_REGION);
        var tables = tableRepository.findByAccount(accountId, region);
        List<Map<String, Object>> list = tables.stream().map(this::tableToMap).collect(Collectors.toList());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Tables", list);
        return result;
    }

    private Object describeTable(Map<String, String> params) {
        String name = params.get("name");
        if (name == null || name.isBlank()) throw new ValidationException("Missing required parameter: name");
        String accountId = params.getOrDefault("accountId", DEFAULT_ACCOUNT);
        String region = params.getOrDefault("region", DEFAULT_REGION);
        TableDescription desc = tableManager.describeTable(accountId, region, name);
        return tableDescToMap(desc);
    }

    private Object createTable(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) jsonParser.parse(body);
        requireField(b, "TableName");
        requireField(b, "PartitionKeyName");
        requireField(b, "PartitionKeyType");
        requireField(b, "ReadCapacityUnits");
        requireField(b, "WriteCapacityUnits");

        String pkName = (String) b.get("PartitionKeyName");
        AttributeType pkType = AttributeType.valueOf(((String) b.get("PartitionKeyType")).toUpperCase());
        AttributeDefinition pk = new AttributeDefinition(pkName, pkType);

        AttributeDefinition sk = null;
        if (b.containsKey("SortKeyName") && b.get("SortKeyName") != null) {
            String skName = (String) b.get("SortKeyName");
            AttributeType skType = AttributeType.valueOf(
                    ((String) b.getOrDefault("SortKeyType", "STRING")).toUpperCase());
            sk = new AttributeDefinition(skName, skType);
        }

        KeySchema keySchema = new KeySchema(pk, sk);
        long rcu = ((Number) b.get("ReadCapacityUnits")).longValue();
        long wcu = ((Number) b.get("WriteCapacityUnits")).longValue();
        ProvisionedThroughput throughput = new ProvisionedThroughput(rcu, wcu);

        StreamSpecification streamSpec = null;
        if (Boolean.TRUE.equals(b.get("StreamEnabled"))) {
            String viewType = (String) b.getOrDefault("StreamViewType", "NEW_AND_OLD_IMAGES");
            streamSpec = new StreamSpecification(true, StreamViewType.valueOf(viewType));
        }

        List<LSIDefinition> lsis = parseLSIs(b);
        List<GSIDefinition> gsis = parseGSIs(b);

        String accountId = (String) b.getOrDefault("AccountId", DEFAULT_ACCOUNT);
        String region = (String) b.getOrDefault("Region", DEFAULT_REGION);

        CreateTableRequest request = new CreateTableRequest(
                accountId, region, (String) b.get("TableName"),
                keySchema, throughput, lsis, gsis, streamSpec);

        TableDescription desc = tableManager.createTable(request);
        LOGGER.info("CreateTable: " + desc.getTableName());
        return tableDescToMap(desc);
    }

    private Object deleteTable(Map<String, String> params) {
        String name = params.get("name");
        if (name == null || name.isBlank()) throw new ValidationException("Missing required parameter: name");
        String accountId = params.getOrDefault("accountId", DEFAULT_ACCOUNT);
        String region = params.getOrDefault("region", DEFAULT_REGION);
        tableManager.deleteTable(accountId, region, name);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Deleted", true);
        result.put("TableName", name);
        return result;
    }

    // =========================================================================
    // Items
    // =========================================================================

    private Object handleItems(String method, String sub, HttpExchange exchange) throws Exception {
        if (!"POST".equals(method)) {
            throw new WebException("MethodNotAllowed", "Items operations require POST");
        }
        return switch (sub) {
            case "put" -> handlePutItem(exchange);
            case "get" -> handleGetItem(exchange);
            case "delete" -> handleDeleteItem(exchange);
            case "query" -> handleQuery(exchange);
            default -> throw new WebException("InvalidAction", "Unknown item action: " + sub);
        };
    }

    private Object handlePutItem(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) jsonParser.parse(body);
        requireField(b, "TableName");
        requireField(b, "Item");

        String tableName = (String) b.get("TableName");
        @SuppressWarnings("unchecked")
        Map<String, Object> rawItem = (Map<String, Object>) b.get("Item");
        Map<String, AttributeValue> item = parseAttributes(rawItem);

        String pk = (String) b.get("PartitionKey");
        String sk = (String) b.getOrDefault("SortKey", null);
        String condition = (String) b.getOrDefault("ConditionExpression", null);

        PutItemRequest request = new PutItemRequest(tableName, pk, sk, item, condition);
        itemOperationService.putItem(request);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Success", true);
        return result;
    }

    private Object handleGetItem(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) jsonParser.parse(body);
        requireField(b, "TableName");
        requireField(b, "PartitionKey");

        String tableName = (String) b.get("TableName");
        String pk = (String) b.get("PartitionKey");
        String sk = (String) b.getOrDefault("SortKey", null);
        boolean consistent = Boolean.TRUE.equals(b.get("ConsistentRead"));

        GetItemRequest request = new GetItemRequest(tableName, pk, sk, consistent, null);
        GetItemResult result = itemOperationService.getItem(request);

        Map<String, Object> response = new LinkedHashMap<>();
        if (result.getItem() != null) {
            response.put("Item", serializeAttributes(result.getItem()));
            response.put("Found", true);
        } else {
            response.put("Item", null);
            response.put("Found", false);
        }
        return response;
    }

    private Object handleDeleteItem(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) jsonParser.parse(body);
        requireField(b, "TableName");
        requireField(b, "PartitionKey");

        String tableName = (String) b.get("TableName");
        String pk = (String) b.get("PartitionKey");
        String sk = (String) b.getOrDefault("SortKey", null);
        String condition = (String) b.getOrDefault("ConditionExpression", null);

        DeleteItemRequest request = new DeleteItemRequest(tableName, pk, sk, condition);
        itemOperationService.deleteItem(request);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Success", true);
        return result;
    }

    private Object handleQuery(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) jsonParser.parse(body);
        requireField(b, "TableName");
        requireField(b, "PartitionKey");

        String tableName = (String) b.get("TableName");
        String pk = (String) b.get("PartitionKey");
        String indexName = (String) b.getOrDefault("IndexName", null);
        boolean consistent = Boolean.TRUE.equals(b.get("ConsistentRead"));
        Integer limit = b.containsKey("Limit") ? ((Number) b.get("Limit")).intValue() : null;

        String keyCondition = (String) b.getOrDefault("KeyConditionExpression", "pk = :pk");
        Map<String, AttributeValue> exprValues = new HashMap<>();
        exprValues.put(":pk", new AttributeValue(AttributeType.STRING, pk));
        // For range scan: start from empty string to include items with null sort key
        exprValues.put(":startKey", new AttributeValue(AttributeType.STRING, ""));

        QueryRequest request = new QueryRequest(
                tableName, pk, keyCondition, exprValues, consistent, null, indexName, limit);
        QueryResult qr = itemOperationService.query(request);

        List<Map<String, Object>> items = qr.getItems().stream()
                .map(this::serializeAttributes)
                .collect(Collectors.toList());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Items", items);
        result.put("Count", qr.getCount());
        result.put("LastEvaluatedKey", qr.getLastEvaluatedKey());
        return result;
    }

    // =========================================================================
    // Storage Nodes
    // =========================================================================

    private Object handleStorageNodes(String method, String sub, Map<String, String> params) {
        if (!"GET".equals(method)) {
            throw new WebException("MethodNotAllowed", "Storage nodes only support GET");
        }
        if ("status".equals(sub)) {
            return storageNodeStatus(params);
        }
        return listStorageNodes();
    }

    private Object listStorageNodes() {
        Map<String, Object> result = new LinkedHashMap<>();
        if (storageNodeManager == null) {
            result.put("Nodes", Collections.emptyList());
            return result;
        }
        List<Map<String, Object>> nodes = storageNodeManager.getNodes().values().stream()
                .map(this::nodeInfoToMap)
                .collect(Collectors.toList());
        result.put("Nodes", nodes);
        return result;
    }

    private Object storageNodeStatus(Map<String, String> params) {
        String nodeId = params.get("nodeId");
        if (nodeId == null || nodeId.isBlank()) throw new ValidationException("Missing required parameter: nodeId");
        if (storageNodeManager == null) throw new NotFoundException("StorageNodeNotFound", "No storage node manager");
        StorageNodeStatus status = storageNodeManager.healthCheck(nodeId);
        return nodeStatusToMap(status);
    }

    // =========================================================================
    // Serialization helpers
    // =========================================================================

    private Map<String, Object> tableToMap(com.mycloud.dynamodb.model.Table t) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("TableName", t.getTableName());
        map.put("TableId", t.getTableId());
        map.put("Status", t.getStatus().name());
        map.put("PartitionKey", attrDefToMap(t.getKeySchema().getPartitionKey()));
        map.put("SortKey", t.getKeySchema().getSortKey() != null ? attrDefToMap(t.getKeySchema().getSortKey()) : null);
        map.put("ReadCapacityUnits", t.getThroughput().getReadCapacityUnits());
        map.put("WriteCapacityUnits", t.getThroughput().getWriteCapacityUnits());
        map.put("LSICount", t.getLocalSecondaryIndexes().size());
        map.put("GSICount", t.getGlobalSecondaryIndexes().size());
        map.put("CreatedAt", t.getCreatedAt());
        return map;
    }

    private Map<String, Object> tableDescToMap(TableDescription d) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("TableId", d.getTableId());
        map.put("TableName", d.getTableName());
        map.put("Status", d.getStatus().name());
        map.put("PartitionKey", attrDefToMap(d.getKeySchema().getPartitionKey()));
        map.put("SortKey", d.getKeySchema().getSortKey() != null ? attrDefToMap(d.getKeySchema().getSortKey()) : null);
        map.put("ReadCapacityUnits", d.getThroughput().getReadCapacityUnits());
        map.put("WriteCapacityUnits", d.getThroughput().getWriteCapacityUnits());
        map.put("PartitionCount", d.getPartitionCount());
        map.put("LocalSecondaryIndexes", d.getLocalSecondaryIndexes().stream()
                .map(this::lsiToMap).collect(Collectors.toList()));
        map.put("GlobalSecondaryIndexes", d.getGlobalSecondaryIndexes().stream()
                .map(this::gsiToMap).collect(Collectors.toList()));
        if (d.getStreamSpec() != null) {
            Map<String, Object> stream = new LinkedHashMap<>();
            stream.put("StreamEnabled", d.getStreamSpec().isStreamEnabled());
            stream.put("StreamViewType", d.getStreamSpec().getStreamViewType() != null
                    ? d.getStreamSpec().getStreamViewType().name() : null);
            map.put("StreamSpecification", stream);
        }
        map.put("CreatedAt", d.getCreatedAt());
        return map;
    }

    private Map<String, Object> attrDefToMap(AttributeDefinition ad) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("AttributeName", ad.getAttributeName());
        map.put("AttributeType", ad.getAttributeType().name());
        return map;
    }

    private Map<String, Object> lsiToMap(LSIDefinition lsi) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("IndexName", lsi.getIndexName());
        map.put("SortKey", attrDefToMap(lsi.getSortKey()));
        map.put("ProjectionType", lsi.getProjectionType().name());
        map.put("NonKeyAttributes", lsi.getNonKeyAttributes());
        return map;
    }

    private Map<String, Object> gsiToMap(GSIDefinition gsi) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("IndexName", gsi.getIndexName());
        map.put("PartitionKey", attrDefToMap(gsi.getPartitionKey()));
        map.put("SortKey", gsi.getSortKey() != null ? attrDefToMap(gsi.getSortKey()) : null);
        map.put("ProjectionType", gsi.getProjectionType().name());
        map.put("NonKeyAttributes", gsi.getNonKeyAttributes());
        map.put("ReadCapacityUnits", gsi.getThroughput().getReadCapacityUnits());
        map.put("WriteCapacityUnits", gsi.getThroughput().getWriteCapacityUnits());
        return map;
    }

    private Map<String, Object> nodeInfoToMap(StorageNodeInfo info) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("NodeId", info.getNodeId());
        map.put("AvailabilityZone", info.getAvailabilityZone());
        map.put("Host", info.getHost());
        map.put("Port", info.getPort());
        map.put("Status", info.getStatus().name());
        return map;
    }

    private Map<String, Object> nodeStatusToMap(StorageNodeStatus s) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("NodeId", s.getNodeId());
        map.put("AvailabilityZone", s.getAvailabilityZone());
        map.put("Health", s.getHealth().name());
        map.put("DiskUsageBytes", s.getDiskUsageBytes());
        map.put("WalSizeBytes", s.getWalSizeBytes());
        map.put("LastCheckpointLSN", s.getLastCheckpointLSN());
        map.put("UptimeMs", s.getUptimeMs());
        return map;
    }

    private Map<String, Object> serializeAttributes(Map<String, AttributeValue> attrs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (var entry : attrs.entrySet()) {
            Map<String, Object> av = new LinkedHashMap<>();
            av.put("Type", entry.getValue().getType().name());
            av.put("Value", String.valueOf(entry.getValue().getValue()));
            map.put(entry.getKey(), av);
        }
        return map;
    }

    private Map<String, AttributeValue> parseAttributes(Map<String, Object> raw) {
        Map<String, AttributeValue> attrs = new LinkedHashMap<>();
        for (var entry : raw.entrySet()) {
            if (entry.getValue() instanceof Map<?, ?> avMap) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) avMap;
                String typeStr = (String) m.getOrDefault("Type", "STRING");
                AttributeType type = AttributeType.valueOf(typeStr.toUpperCase());
                Object value = m.get("Value");
                attrs.put(entry.getKey(), new AttributeValue(type, value != null ? value : ""));
            } else {
                // Simple string value
                attrs.put(entry.getKey(), new AttributeValue(AttributeType.STRING,
                        String.valueOf(entry.getValue())));
            }
        }
        return attrs;
    }

    @SuppressWarnings("unchecked")
    private List<LSIDefinition> parseLSIs(Map<String, Object> body) {
        Object raw = body.get("LocalSecondaryIndexes");
        if (!(raw instanceof List<?> list)) return Collections.emptyList();
        List<LSIDefinition> result = new ArrayList<>();
        for (Object item : list) {
            Map<String, Object> m = (Map<String, Object>) item;
            String indexName = (String) m.get("IndexName");
            String skName = (String) m.get("SortKeyName");
            String skType = (String) m.getOrDefault("SortKeyType", "STRING");
            String projType = (String) m.getOrDefault("ProjectionType", "ALL");
            List<String> nonKey = m.containsKey("NonKeyAttributes")
                    ? ((List<?>) m.get("NonKeyAttributes")).stream().map(Object::toString).collect(Collectors.toList())
                    : Collections.emptyList();
            result.add(new LSIDefinition(indexName,
                    new AttributeDefinition(skName, AttributeType.valueOf(skType.toUpperCase())),
                    ProjectionType.valueOf(projType.toUpperCase()), nonKey));
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    private List<GSIDefinition> parseGSIs(Map<String, Object> body) {
        Object raw = body.get("GlobalSecondaryIndexes");
        if (!(raw instanceof List<?> list)) return Collections.emptyList();
        List<GSIDefinition> result = new ArrayList<>();
        for (Object item : list) {
            Map<String, Object> m = (Map<String, Object>) item;
            String indexName = (String) m.get("IndexName");
            String pkName = (String) m.get("PartitionKeyName");
            String pkType = (String) m.getOrDefault("PartitionKeyType", "STRING");
            String skName = (String) m.getOrDefault("SortKeyName", null);
            String skType = (String) m.getOrDefault("SortKeyType", "STRING");
            String projType = (String) m.getOrDefault("ProjectionType", "ALL");
            long rcu = ((Number) m.getOrDefault("ReadCapacityUnits", 5)).longValue();
            long wcu = ((Number) m.getOrDefault("WriteCapacityUnits", 5)).longValue();
            List<String> nonKey = m.containsKey("NonKeyAttributes")
                    ? ((List<?>) m.get("NonKeyAttributes")).stream().map(Object::toString).collect(Collectors.toList())
                    : Collections.emptyList();
            AttributeDefinition gsiSk = skName != null
                    ? new AttributeDefinition(skName, AttributeType.valueOf(skType.toUpperCase())) : null;
            result.add(new GSIDefinition(indexName,
                    new AttributeDefinition(pkName, AttributeType.valueOf(pkType.toUpperCase())),
                    gsiSk, ProjectionType.valueOf(projType.toUpperCase()), nonKey,
                    new ProvisionedThroughput(rcu, wcu)));
        }
        return result;
    }

    private void requireField(Map<String, Object> map, String fieldName) {
        if (!map.containsKey(fieldName) || map.get(fieldName) == null) {
            throw new ValidationException("Missing required field: " + fieldName);
        }
    }
}
