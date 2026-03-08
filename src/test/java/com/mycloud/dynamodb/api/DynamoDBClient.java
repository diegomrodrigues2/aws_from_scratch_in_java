package com.mycloud.dynamodb.api;

import com.mycloud.dynamodb.DynamoDBServiceContext;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.operation.ItemOperationService;

import java.util.Map;

/**
 * Client wrapper for DynamoDB API operations.
 *
 * <p>All item operations are routed through the full stack:
 * WritePipeline/ReadPipeline → GrpcStorageNodeAdapter → C++ StorageNode (finch container).
 */
public class DynamoDBClient {

    private final DynamoDBServiceContext context;
    private final ItemOperationService itemOps;

    public DynamoDBClient(DynamoDBServiceContext context) {
        this.context = context;
        this.itemOps = context.itemOperationService();
    }

    /** Accepts a pre-wired ItemOperationService backed by real gRPC adapters. */
    public DynamoDBClient(DynamoDBServiceContext context, ItemOperationService itemOps) {
        this.context = context;
        this.itemOps = itemOps;
    }

    public TableDescription createTable(CreateTableRequest request) {
        return context.tableManager().createTable(request);
    }

    public TableDescription describeTable(String accountId, String region, String tableName) {
        return context.tableManager().describeTable(accountId, region, tableName);
    }

    public void deleteTable(String tableName) {
        context.tableManager().deleteTable("test-account", "us-east-1", tableName);
    }

    public void putItem(String tableName, String partitionKey, Map<String, AttributeValue> item) {
        AttributeValue skAttr = item.get("sk");
        String sortKey = skAttr != null ? skAttr.getValue().toString() : null;
        itemOps.putItem(new PutItemRequest(tableName, partitionKey, sortKey, item, null));
    }

    public void putItem(String tableName, String partitionKey, Map<String, AttributeValue> item,
                        String conditionExpression) {
        AttributeValue skAttr = item.get("sk");
        String sortKey = skAttr != null ? skAttr.getValue().toString() : null;
        itemOps.putItem(new PutItemRequest(tableName, partitionKey, sortKey, item, conditionExpression));
    }

    public void deleteItem(String tableName, String partitionKey, String sortKey,
                           String conditionExpression) {
        itemOps.deleteItem(new DeleteItemRequest(tableName, partitionKey, sortKey, conditionExpression));
    }

    public GetItemResult getItem(String tableName, String partitionKey, boolean consistentRead) {
        return itemOps.getItem(new GetItemRequest(tableName, partitionKey, null, consistentRead, null));
    }

    public GetItemResult getItem(String tableName, String partitionKey, String sortKey, boolean consistentRead) {
        return itemOps.getItem(new GetItemRequest(tableName, partitionKey, sortKey, consistentRead, null));
    }

    public void deleteItem(String tableName, String partitionKey) {
        itemOps.deleteItem(new DeleteItemRequest(tableName, partitionKey, null, null));
    }

    public void deleteItem(String tableName, String partitionKey, String sortKey) {
        itemOps.deleteItem(new DeleteItemRequest(tableName, partitionKey, sortKey, null));
    }
    public UpdateItemResult updateItem(UpdateItemRequest request) {
        return itemOps.updateItem(request);
    }

    public QueryResult query(QueryRequest request) {
        return itemOps.query(request);
    }

    public TransactWriteResult transactWriteItems(TransactWriteRequest request) {
        throw new UnsupportedOperationException("transactWriteItems not yet implemented in client");
    }

    public DynamoDBServiceContext context() {
        return context;
    }
}
