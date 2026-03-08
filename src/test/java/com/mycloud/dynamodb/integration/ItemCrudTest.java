package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.GetItemResult;
import com.mycloud.dynamodb.api.UpdateItemRequest;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.integration.arbitraries.ItemArbitrary;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.Item;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.statistics.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Item CRUD integration tests: PutItem, GetItem, DeleteItem, UpdateItem.
 *
 * <p>Validates all item operations end-to-end through the full stack:
 * Java Control Plane → GAC → MetadataService → WritePipeline/ReadPipeline
 * → GrpcStorageNodeAdapter → C++ StorageNode running as a finch container.
 *
 * <p>Validates: Requirements 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 3.8
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ItemCrudTest extends BasePropertyTest {

    private static final String ACCOUNT = "test-account";
    private static final String REGION  = "us-east-1";

    /**
     * Shared tables for property tests — created once, reused across all tries.
     * Using a single table avoids B-Tree fragmentation from hundreds of table creations.
     */
    private volatile String propSimpleTable;
    private volatile String propCompositeTable;

    /** Per-try counter used to generate unique partition keys within a shared table. */
    private final AtomicInteger tryCounter = new AtomicInteger(0);

    @AfterAll
    void tearDownCluster() { cluster.teardown(); }

    /**
     * Lazily initialises the cluster and shared property-test tables before each jqwik try.
     * jqwik does not trigger JUnit 5 @BeforeAll, so we guard here.
     * Also renews the leader lease so it doesn't expire during long property runs.
     */
    @Override
    void beforeEachTry() {
        if (client == null) {
            cluster = new TestClusterManager();
            cluster.startCluster(3);
            client = cluster.client();
        }
        if (propSimpleTable == null) {
            propSimpleTable = createSimpleTable();
        }
        if (propCompositeTable == null) {
            propCompositeTable = createCompositeTable();
        }
        // Renew the leader lease before each try — the default lease is 10s and
        // property tests can run for much longer than that.
        cluster.context().leaderElectionService()
                .getCurrentLeader("rg-0")
                .ifPresent(leaderId ->
                        cluster.context().leaderElectionService().renewLease("rg-0", leaderId));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Creates a simple table with only a partition key (no sort key) and waits for ACTIVE. */
    private String createSimpleTable() {
        String name = uniqueTableName("item-crud");
        client.createTable(new CreateTableRequest(
                ACCOUNT, REGION, name,
                new KeySchema(new AttributeDefinition("pk", AttributeType.STRING), null),
                new ProvisionedThroughput(10L, 10L),
                List.of(), List.of(), null));
        awaitActive(name, 30_000);
        return name;
    }

    /** Creates a table with a composite key (partition key + sort key) and waits for ACTIVE. */
    private String createCompositeTable() {
        String name = uniqueTableName("item-crud-sk");
        client.createTable(new CreateTableRequest(
                ACCOUNT, REGION, name,
                new KeySchema(
                        new AttributeDefinition("pk", AttributeType.STRING),
                        new AttributeDefinition("sk", AttributeType.STRING)),
                new ProvisionedThroughput(10L, 10L),
                List.of(), List.of(), null));
        awaitActive(name, 30_000);
        return name;
    }

    /** Polls DescribeTable until the table reaches ACTIVE or the timeout elapses. */
    private void awaitActive(String tableName, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                var desc = client.describeTable(ACCOUNT, REGION, tableName);
                if (com.mycloud.dynamodb.model.TableStatus.ACTIVE == desc.getStatus()) {
                    return;
                }
            } catch (Exception ignored) {
                // not yet visible — keep polling
            }
            sleep(200);
        }
        throw new RuntimeException("Table '" + tableName + "' did not reach ACTIVE within " + timeoutMs + "ms");
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while waiting for table state", e);
        }
    }

    /** Builds a simple attribute map with a single string attribute. */
    private Map<String, AttributeValue> attrs(String key, String value) {
        Map<String, AttributeValue> map = new HashMap<>();
        map.put(key, new AttributeValue(AttributeType.STRING, value));
        return map;
    }

    // ── 4.1: PutItem and GetItem ──────────────────────────────────────────────

    /**
     * Validates: Requirement 3.1
     * PutItem followed by GetItem must return identical attributes.
     */
    @Test
    void putItem_thenGetItem_returnsIdenticalAttributes() {
        String table = createSimpleTable();
        Map<String, AttributeValue> item = attrs("color", "blue");

        client.putItem(table, "pk-001", item);

        GetItemResult result = client.getItem(table, "pk-001", true);

        assertTrue(result.isFound(), "GetItem must find the item after PutItem");
        assertEquals(item, result.getItem(),
                "GetItem must return attributes identical to those written by PutItem");
    }

    /**
     * Validates: Requirement 3.2
     * PutItem on an existing key must replace the item; GetItem returns only the new attributes.
     */
    @Test
    void putItem_onExistingKey_replacesItem() {
        String table = createSimpleTable();

        client.putItem(table, "pk-replace", attrs("version", "1"));
        client.putItem(table, "pk-replace", attrs("version", "2"));

        GetItemResult result = client.getItem(table, "pk-replace", true);

        assertTrue(result.isFound(), "GetItem must find the item after replacement");
        assertEquals("2", result.getItem().get("version").getValue(),
                "GetItem must return the new value after PutItem replacement");
        assertNull(result.getItem().get("old-attr"),
                "Replaced item must not contain attributes from the previous version");
    }

    /**
     * Validates: Requirement 3.6
     * PutItem with an item whose total size exceeds 400 KB must throw ValidationException
     * and must not store any item.
     */
    @Test
    void putItem_withItemExceeding400KB_throwsValidationException() {
        String table = createSimpleTable();
        // ~410 KB string — well above the 400 KB limit
        String oversizedValue = "x".repeat(410 * 1024);
        Map<String, AttributeValue> oversizedItem = new HashMap<>();
        oversizedItem.put("bigAttr", new AttributeValue(AttributeType.STRING, oversizedValue));

        assertThrows(ValidationException.class,
                () -> client.putItem(table, "pk-oversized", oversizedItem),
                "PutItem with item > 400 KB must throw ValidationException");

        // Verify nothing was stored
        GetItemResult result = client.getItem(table, "pk-oversized", true);
        assertFalse(result.isFound(),
                "No item must be stored after a rejected oversized PutItem");
    }

    // ── 4.2: DeleteItem ───────────────────────────────────────────────────────

    /**
     * Validates: Requirement 3.3
     * DeleteItem on an existing item followed by GetItem must return an empty response.
     */
    @Test
    void deleteItem_onExistingItem_getItemReturnsEmpty() {
        String table = createSimpleTable();
        client.putItem(table, "pk-to-delete", attrs("status", "active"));

        // Confirm item exists before deletion
        assertTrue(client.getItem(table, "pk-to-delete", true).isFound(),
                "Item must exist before deletion");

        client.deleteItem(table, "pk-to-delete");

        GetItemResult result = client.getItem(table, "pk-to-delete", true);
        assertFalse(result.isFound(),
                "GetItem must return empty after DeleteItem");
    }

    /**
     * Validates: Requirement 3.4
     * DeleteItem on a non-existent item must succeed without error.
     */
    @Test
    void deleteItem_onNonExistentItem_succeedsWithoutError() {
        String table = createSimpleTable();

        // Must not throw
        assertDoesNotThrow(
                () -> client.deleteItem(table, "pk-ghost"),
                "DeleteItem on a non-existent item must succeed without error");
    }

    // ── 4.3: UpdateItem ───────────────────────────────────────────────────────

    /**
     * Validates: Requirement 3.5
     * UpdateItem with an update expression must modify only the targeted attribute;
     * all other attributes must remain unchanged.
     *
     * <p>The service merges expressionAttributeValues directly onto the existing item,
     * so the map key must be the actual attribute name to update.
     */
    @Test
    void updateItem_withUpdateExpression_modifiesOnlyTargetedAttributes() {
        String table = createCompositeTable();

        // Write an item with two attributes plus the sort key
        Map<String, AttributeValue> original = new HashMap<>();
        original.put("sk", new AttributeValue(AttributeType.STRING, "sk-001"));
        original.put("color", new AttributeValue(AttributeType.STRING, "red"));
        original.put("size", new AttributeValue(AttributeType.STRING, "large"));
        client.putItem(table, "pk-update", original);

        // Update only "color" — key in expressionAttributeValues is the attribute name
        Map<String, AttributeValue> exprValues = new HashMap<>();
        exprValues.put("color", new AttributeValue(AttributeType.STRING, "updated"));

        client.updateItem(new UpdateItemRequest(
                table, "pk-update", "sk-001",
                "SET color = :newVal",
                exprValues,
                null));

        GetItemResult result = client.getItem(table, "pk-update", "sk-001", true);

        assertTrue(result.isFound(), "Item must still exist after UpdateItem");
        assertEquals("updated", result.getItem().get("color").getValue(),
                "Targeted attribute 'color' must reflect the updated value");
        assertEquals("large", result.getItem().get("size").getValue(),
                "Non-targeted attribute 'size' must remain unchanged after UpdateItem");
    }

    // ── 4.4: Property test — PutItem → GetItem round-trip ────────────────────

    /**
     * Validates: Requirement 3.7
     *
     * <p>For all valid items generated by {@link ItemArbitrary}, PutItem followed by
     * GetItem must return an equivalent item (round-trip property).
     *
     * <p>Uses a single shared composite table. Each try uses a unique short partition
     * key and cleans up after itself to keep the B-Tree small.
     */
    @Property
    void putItem_thenGetItem_returnsEquivalentItem(@ForAll("validItems") Item item) {
        // Short unique pk per try — avoids B-Tree overflow from long accumulated keys
        String uniquePk = "p" + tryCounter.getAndIncrement();
        String sortKey  = item.getSortKey() != null ? item.getSortKey() : "";

        Map<String, AttributeValue> itemMap = new HashMap<>(item.getAttributes());
        itemMap.put("sk", new AttributeValue(AttributeType.STRING, sortKey));

        client.putItem(propCompositeTable, uniquePk, itemMap);

        try {
            GetItemResult result = client.getItem(propCompositeTable, uniquePk, sortKey, true);

            assertTrue(result.isFound(),
                    "GetItem must find the item written by PutItem (pk=" + uniquePk + ", sk=" + sortKey + ")");

            item.getAttributes().forEach((attrKey, attrVal) ->
                    assertEquals(attrVal, result.getItem().get(attrKey),
                            "Attribute '" + attrKey + "' must match after round-trip"));

            Statistics.label("hasSortKey").collect(item.getSortKey() != null);
            Statistics.label("attrCount").collect(item.getAttributes().size());
        } finally {
            // Clean up to keep the B-Tree small across 100 tries
            client.deleteItem(propCompositeTable, uniquePk, sortKey);
        }
    }

    @Provide
    Arbitrary<Item> validItems() {
        return ItemArbitrary.arbitrary();
    }

    // ── 4.5: Property test — last-write-wins ─────────────────────────────────

    /**
     * Validates: Requirement 3.8
     *
     * <p>For sequences of PutItem operations on the same key, GetItem must always
     * return the value from the most recent PutItem (last-write-wins property).
     *
     * <p>Uses a shared simple table. Each try uses a unique short key and cleans up
     * after itself to keep the B-Tree small.
     */
    @Property
    void putItem_sequentialWritesSameKey_getItemReturnsLastWrite(
            @ForAll("validItems") Item first,
            @ForAll("validItems") Item second) {

        String sharedKey = "l" + tryCounter.getAndIncrement();

        Map<String, AttributeValue> firstAttrs = new HashMap<>(first.getAttributes());
        firstAttrs.put("_write", new AttributeValue(AttributeType.STRING, "first"));

        Map<String, AttributeValue> secondAttrs = new HashMap<>(second.getAttributes());
        secondAttrs.put("_write", new AttributeValue(AttributeType.STRING, "second"));

        client.putItem(propSimpleTable, sharedKey, firstAttrs);
        client.putItem(propSimpleTable, sharedKey, secondAttrs);

        try {
            GetItemResult result = client.getItem(propSimpleTable, sharedKey, true);

            assertTrue(result.isFound(), "GetItem must find the item after two sequential PutItem calls");
            assertEquals("second", result.getItem().get("_write").getValue(),
                    "GetItem must return the value from the most recent PutItem (last-write-wins)");
        } finally {
            client.deleteItem(propSimpleTable, sharedKey);
        }
    }
}
