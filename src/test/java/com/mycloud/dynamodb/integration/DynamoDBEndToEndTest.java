package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.GetItemResult;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.api.TableDescription;
import com.mycloud.dynamodb.exception.ResourceNotFoundException;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.TableStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end integration tests against real C++ StorageNodes in finch containers.
 * No mocks. Full stack: Java Control Plane → gRPC → C++ StorageNode.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DynamoDBEndToEndTest extends BaseIntegrationTest {

    private static final String ACCOUNT = "test-account";
    private static final String REGION  = "us-east-1";

    @AfterAll
    void tearDownCluster() { cluster.teardown(); }

    private AttributeValue str(String v) { return new AttributeValue(AttributeType.STRING, v); }
    private AttributeValue num(String v) { return new AttributeValue(AttributeType.NUMBER, v); }

    private String createTable(String prefix) {
        String name = uniqueTableName(prefix);
        client.createTable(new CreateTableRequest(
            ACCOUNT, REGION, name,
            new KeySchema(
                new AttributeDefinition("pk", AttributeType.STRING),
                new AttributeDefinition("sk", AttributeType.STRING)),
            new ProvisionedThroughput(100L, 100L),
            List.of(), List.of(), null));
        return name;
    }

    // ── Table Lifecycle (Req 2) ──────────────────────────────────────────────

    @Test
    void createTable_transitionsToActive_andReturnsCorrectKeySchema() {
        String name = createTable("e2e-create");
        TableDescription desc = client.describeTable(ACCOUNT, REGION, name);
        assertEquals(TableStatus.ACTIVE, desc.getStatus());
        assertEquals("pk", desc.getKeySchema().getPartitionKey().getAttributeName());
        assertEquals("sk", desc.getKeySchema().getSortKey().getAttributeName());
    }

    @Test
    void deleteTable_removesTable() {
        String name = createTable("e2e-delete");
        client.deleteTable(name);
        assertThrows(ResourceNotFoundException.class,
            () -> client.describeTable(ACCOUNT, REGION, name));
    }

    // ── Item CRUD (Req 3) ────────────────────────────────────────────────────

    @Test
    void putItem_thenGetItem_returnsIdenticalAttributes() {
        String table = createTable("e2e-crud");
        // Write with explicit sk in item map so DynamoDBClient extracts it
        client.putItem(table, "user-1",
            Map.of("pk", str("user-1"), "sk", str("profile"),
                   "name", str("Alice"), "age", num("30")));

        GetItemResult result = client.getItem(table, "user-1", "profile", true);
        assertNotNull(result.getItem(), "Item must be found after PutItem");
        assertEquals("Alice", result.getItem().get("name").getValue());
        assertEquals("30",    result.getItem().get("age").getValue());
    }

    @Test
    void putItem_onExistingKey_replacesItem() {
        String table = createTable("e2e-replace");
        client.putItem(table, "pk-1",
            Map.of("pk", str("pk-1"), "sk", str("s"), "old", str("value")));
        client.putItem(table, "pk-1",
            Map.of("pk", str("pk-1"), "sk", str("s"), "new", str("replaced")));

        GetItemResult result = client.getItem(table, "pk-1", "s", true);
        assertNotNull(result.getItem());
        assertNull(result.getItem().get("old"), "Old attribute must be gone");
        assertEquals("replaced", result.getItem().get("new").getValue());
    }

    @Test
    void deleteItem_removesItem_andDeleteOnMissingSucceeds() {
        String table = createTable("e2e-del-item");
        client.putItem(table, "del-pk",
            Map.of("pk", str("del-pk"), "sk", str("s"), "val", str("x")));

        client.deleteItem(table, "del-pk", "s");
        GetItemResult after = client.getItem(table, "del-pk", "s", true);
        assertNull(after.getItem(), "Item must be absent after DeleteItem");

        assertDoesNotThrow(() -> client.deleteItem(table, "ghost-pk", "s"));
    }

    // ── Query (Req 4) ────────────────────────────────────────────────────────

    @Test
    void query_returnsAllItemsOrderedBySortKey() {
        String table = createTable("e2e-query");
        String pk = "qpk-1";
        client.putItem(table, pk, Map.of("pk", str(pk), "sk", str("c"), "val", str("C")));
        client.putItem(table, pk, Map.of("pk", str(pk), "sk", str("a"), "val", str("A")));
        client.putItem(table, pk, Map.of("pk", str(pk), "sk", str("b"), "val", str("B")));

        QueryResult result = client.query(new QueryRequest(
            table, pk, "pk = :pk",
            Map.of(":pk", str(pk), ":startKey", str("")),
            true, null, null, null));

        assertEquals(3, result.getItems().size(), "All 3 items must be returned");
        assertEquals("a", result.getItems().get(0).get("sk").getValue());
        assertEquals("b", result.getItems().get(1).get("sk").getValue());
        assertEquals("c", result.getItems().get(2).get("sk").getValue());
    }

    @Test
    void query_onEmptyPartition_returnsEmpty() {
        String table = createTable("e2e-query-empty");
        QueryResult result = client.query(new QueryRequest(
            table, "no-such-pk", "pk = :pk",
            Map.of(":pk", str("no-such-pk"), ":startKey", str("")),
            false, null, null, null));
        assertTrue(result.getItems().isEmpty());
    }

    // ── Full-stack scenario (Req 21.1) ───────────────────────────────────────

    @Test
    void fullStack_createPutGetQueryDeleteTable() {
        String table = createTable("e2e-fullstack");

        // PutItem → WritePipeline → gRPC → C++ StorageNode
        client.putItem(table, "fs-pk",
            Map.of("pk", str("fs-pk"), "sk", str("1"), "val", str("initial")));

        // GetItem strong → ReadPipeline → gRPC → C++ StorageNode
        GetItemResult get1 = client.getItem(table, "fs-pk", "1", true);
        assertNotNull(get1.getItem());
        assertEquals("initial", get1.getItem().get("val").getValue());

        // Query → RangeScan → C++ B-Tree
        QueryResult qr = client.query(new QueryRequest(
            table, "fs-pk", "pk = :pk",
            Map.of(":pk", str("fs-pk"), ":startKey", str("")),
            false, null, null, null));
        assertEquals(1, qr.getItems().size());

        // DeleteItem
        client.deleteItem(table, "fs-pk", "1");
        assertNull(client.getItem(table, "fs-pk", "1", true).getItem());

        // DescribeTable
        assertEquals(TableStatus.ACTIVE, client.describeTable(ACCOUNT, REGION, table).getStatus());

        // DeleteTable
        client.deleteTable(table);
        assertThrows(ResourceNotFoundException.class,
            () -> client.describeTable(ACCOUNT, REGION, table));
    }
}
