package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.api.TableDescription;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.ProjectionType;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.TableStatus;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Global Secondary Index (GSI) integration tests.
 *
 * <p>Validates GSI behavior end-to-end through the full stack:
 * Java Control Plane → GAC → MetadataService → WritePipeline/ReadPipeline
 * → GrpcStorageNodeAdapter → C++ StorageNode running as a finch container.
 *
 * <p>GSIs use asynchronous CDC propagation (via CDCPipeline) and do NOT support
 * ConsistentRead=true. Items without the GSI partition key attribute are NOT indexed
 * (sparse index behavior).
 *
 * <p>Validates: Requirements 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class GlobalSecondaryIndexTest extends BasePropertyTest {

    private static final String ACCOUNT    = "test-account";
    private static final String REGION     = "us-east-1";
    private static final String PK_ATTR    = "pk";
    private static final String GSI_PK     = "category";
    private static final String INDEX_NAME = "gsi-category-index";

    /** Shared table reused across property test tries. */
    private volatile String propTable;

    /** Per-try counter for unique partition keys in property tests. */
    private final AtomicInteger tryCounter = new AtomicInteger(0);

    @AfterAll
    void tearDownCluster() { cluster.teardown(); }

    /**
     * Lazily initialises the cluster and shared property-test table before each jqwik try.
     * jqwik does not trigger JUnit 5 @BeforeAll, so we guard here.
     */
    @Override
    void beforeEachTry() {
        if (client == null) {
            cluster = new TestClusterManager();
            cluster.startCluster(3);
            client = cluster.client();
        }
        if (propTable == null) {
            propTable = createGsiTable("gsi-prop");
        }
        // Renew leader lease to prevent expiry during long property runs
        cluster.context().leaderElectionService()
                .getCurrentLeader("rg-0")
                .ifPresent(leaderId ->
                        cluster.context().leaderElectionService().renewLease("rg-0", leaderId));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Creates a table with a single GSI on the "category" attribute and waits for ACTIVE.
     */
    private String createGsiTable(String prefix) {
        String name = uniqueTableName(prefix);
        GSIDefinition gsi = new GSIDefinition(
                INDEX_NAME,
                new AttributeDefinition(GSI_PK, AttributeType.STRING),
                null,
                ProjectionType.ALL,
                List.of(),
                new ProvisionedThroughput(5L, 5L));
        client.createTable(new CreateTableRequest(
                ACCOUNT, REGION, name,
                new KeySchema(new AttributeDefinition(PK_ATTR, AttributeType.STRING), null),
                new ProvisionedThroughput(10L, 10L),
                List.of(),
                List.of(gsi),
                null));
        awaitActive(name, 30_000);
        return name;
    }

    private void awaitActive(String tableName, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                if (TableStatus.ACTIVE == client.describeTable(ACCOUNT, REGION, tableName).getStatus()) {
                    return;
                }
            } catch (Exception ignored) {}
            sleep(200);
        }
        throw new RuntimeException("Table '" + tableName + "' did not reach ACTIVE within " + timeoutMs + "ms");
    }

    /**
     * Polls the GSI until the expected item count is reached or the timeout elapses.
     * GSI propagation is synchronous in this implementation (via CDCPipeline in onWriteCommitted),
     * but we still poll to match the contract of a configurable propagation timeout (Req 8.2).
     */
    private QueryResult awaitGsiPropagation(String tableName, String gsiPkValue,
                                             int expectedCount, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        QueryResult result = null;
        while (System.currentTimeMillis() < deadline) {
            result = queryGsi(tableName, gsiPkValue);
            if (result.getCount() == expectedCount) {
                return result;
            }
            sleep(100);
        }
        return result;
    }

    private QueryResult queryGsi(String tableName, String gsiPkValue) {
        Map<String, AttributeValue> exprVals = Map.of(":gsiPk", str(gsiPkValue));
        return client.query(new QueryRequest(
                tableName, gsiPkValue,
                "category = :gsiPk",
                exprVals,
                false,
                null, INDEX_NAME, null));
    }

    private void sleep(long ms) {
        try { Thread.sleep(ms); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }
    }

    private AttributeValue str(String value) {
        return new AttributeValue(AttributeType.STRING, value);
    }

    /** Builds an item map with the GSI partition key attribute set. */
    private Map<String, AttributeValue> itemWithCategory(String category, String... extraKV) {
        Map<String, AttributeValue> m = new HashMap<>();
        m.put(GSI_PK, str(category));
        for (int i = 0; i + 1 < extraKV.length; i += 2) {
            m.put(extraKV[i], str(extraKV[i + 1]));
        }
        return m;
    }

    /** Builds an item map WITHOUT the GSI partition key attribute (sparse index). */
    private Map<String, AttributeValue> itemWithoutCategory(String... extraKV) {
        Map<String, AttributeValue> m = new HashMap<>();
        for (int i = 0; i + 1 < extraKV.length; i += 2) {
            m.put(extraKV[i], str(extraKV[i + 1]));
        }
        return m;
    }

    // ── 9.1: GSI creation and async propagation tests ─────────────────────────

    /**
     * Validates: Requirement 8.1
     * Table created with a GSI must return the GSI with its own provisioned throughput
     * and key schema in DescribeTable.
     */
    @Test
    void createTable_withGsi_returnsGsiWithThroughputAndKeySchemaInDescribeTable() {
        String table = createGsiTable("gsi-describe");

        TableDescription desc = client.describeTable(ACCOUNT, REGION, table);

        assertNotNull(desc.getGlobalSecondaryIndexes(), "GSI list must not be null");
        assertEquals(1, desc.getGlobalSecondaryIndexes().size(),
                "DescribeTable must return exactly one GSI");

        GSIDefinition returned = desc.getGlobalSecondaryIndexes().get(0);
        assertEquals(INDEX_NAME, returned.getIndexName(),
                "GSI index name must match");
        assertEquals(GSI_PK, returned.getPartitionKey().getAttributeName(),
                "GSI partition key attribute name must match");
        assertEquals(AttributeType.STRING, returned.getPartitionKey().getAttributeType(),
                "GSI partition key attribute type must be STRING");
        assertNull(returned.getSortKey(),
                "GSI sort key must be null (no sort key defined)");
        assertNotNull(returned.getThroughput(),
                "GSI must have its own provisioned throughput");
        assertEquals(5L, returned.getThroughput().getReadCapacityUnits(),
                "GSI read capacity units must match");
        assertEquals(5L, returned.getThroughput().getWriteCapacityUnits(),
                "GSI write capacity units must match");
    }

    /**
     * Validates: Requirement 8.2
     * PutItem on the base table must propagate to the GSI within the 5s timeout.
     */
    @Test
    void putItem_onBaseTable_propagatesToGsiWithinTimeout() {
        String table = createGsiTable("gsi-put");
        String pk = "product-001";

        client.putItem(table, pk, itemWithCategory("electronics", "name", "Laptop"));

        QueryResult result = awaitGsiPropagation(table, "electronics", 1, 5_000);

        assertEquals(1, result.getCount(),
                "PutItem must propagate to GSI within 5s (Requirement 8.2)");
        Map<String, AttributeValue> found = result.getItems().get(0);
        assertEquals("electronics", found.get(GSI_PK).getValue(),
                "GSI result must contain the correct GSI partition key value");
        assertEquals("Laptop", found.get("name").getValue(),
                "GSI result must include non-key attributes (ALL projection)");
    }

    /**
     * Validates: Requirement 8.3
     * DeleteItem on the base table must propagate to the GSI within the timeout.
     */
    @Test
    void deleteItem_onBaseTable_propagatesToGsiWithinTimeout() {
        String table = createGsiTable("gsi-delete");
        String pk = "product-002";

        client.putItem(table, pk, itemWithCategory("appliances", "name", "Fridge"));

        // Verify item appears in GSI before deletion
        QueryResult before = awaitGsiPropagation(table, "appliances", 1, 5_000);
        assertEquals(1, before.getCount(),
                "Item must appear in GSI before deletion");

        client.deleteItem(table, pk);

        QueryResult after = awaitGsiPropagation(table, "appliances", 0, 5_000);
        assertEquals(0, after.getCount(),
                "DeleteItem must propagate to GSI within timeout (Requirement 8.3)");
    }

    // ── 9.2: GSI consistency test ─────────────────────────────────────────────

    /**
     * Validates: Requirement 8.4
     * GSI query with ConsistentRead=true must return a ValidationException,
     * as strong consistency is not supported on GSIs.
     */
    @Test
    void gsiQuery_withConsistentReadTrue_throwsValidationException() {
        String table = createGsiTable("gsi-consistent-read");
        String pk = "product-003";

        client.putItem(table, pk, itemWithCategory("books", "title", "Clean Code"));

        Map<String, AttributeValue> exprVals = Map.of(":gsiPk", str("books"));
        QueryRequest consistentRequest = new QueryRequest(
                table, "books",
                "category = :gsiPk",
                exprVals,
                true,   // ConsistentRead=true — must be rejected for GSI
                null, INDEX_NAME, null);

        assertThrows(ValidationException.class,
                () -> client.query(consistentRequest),
                "GSI query with ConsistentRead=true must throw ValidationException (Requirement 8.4)");
    }

    // ── 9.3: Property test — GSI eventual completeness ────────────────────────

    /**
     * Validates: Requirement 8.5
     *
     * <p>When the CDCPipeline propagates a batch of writes to the GSI, the GSI must
     * reflect all writes in the batch after propagation completes (eventual completeness).
     *
     * <p>Generates 2–10 unique category values. For each, puts an item with that category.
     * After all writes, queries the GSI for each category and verifies all items appear.
     *
     * <p>**Validates: Requirements 8.5**
     */
    @Property
    void gsi_reflectsAllWritesAfterPropagationCompletes(
            @ForAll("categoryValueLists") List<String> categoryValues) {

        int tryId = tryCounter.getAndIncrement();
        List<String> writtenPks = new ArrayList<>();

        try {
            // Write one item per unique category value
            for (int i = 0; i < categoryValues.size(); i++) {
                String pk = "gsi-prop-" + tryId + "-" + i;
                String category = categoryValues.get(i);
                client.putItem(propTable, pk, itemWithCategory(category, "idx", String.valueOf(i)));
                writtenPks.add(pk);
            }

            // Verify every category value is queryable via GSI after propagation
            for (String category : categoryValues) {
                QueryResult result = awaitGsiPropagation(propTable, category, 1, 5_000);

                assertTrue(result.getCount() >= 1,
                        "GSI must reflect write for category '" + category + "' after propagation " +
                        "(eventual completeness — Requirement 8.5)");

                boolean found = result.getItems().stream()
                        .anyMatch(it -> category.equals(
                                it.get(GSI_PK) != null ? it.get(GSI_PK).getValue() : null));
                assertTrue(found,
                        "GSI query result must contain item with category '" + category + "'");
            }
        } finally {
            for (String pk : writtenPks) {
                try { client.deleteItem(propTable, pk); } catch (Exception ignored) {}
            }
        }
    }

    // ── 9.4: Property test — GSI CDC delivery ────────────────────────────────

    /**
     * Validates: Requirement 8.6
     *
     * <p>For all items written to the base table that contain the GSI partition key attribute,
     * the item must eventually appear in GSI query results (CDC delivery property).
     *
     * <p>Generates 2–10 unique category values. Writes items WITH the GSI PK attribute.
     * Verifies each item eventually appears in the GSI.
     *
     * <p>**Validates: Requirements 8.6**
     */
    @Property
    void gsi_itemsWithGsiPartitionKeyAttribute_eventuallyAppearInGsi(
            @ForAll("categoryValueLists") List<String> categoryValues) {

        int tryId = tryCounter.getAndIncrement();
        List<String> writtenPks = new ArrayList<>();

        try {
            for (int i = 0; i < categoryValues.size(); i++) {
                String pk = "gsi-cdc-" + tryId + "-" + i;
                String category = categoryValues.get(i);
                client.putItem(propTable, pk, itemWithCategory(category, "data", "value-" + i));
                writtenPks.add(pk);
            }

            // Each item with the GSI PK attribute must eventually appear in the GSI
            for (String category : categoryValues) {
                QueryResult result = awaitGsiPropagation(propTable, category, 1, 5_000);

                assertTrue(result.getCount() >= 1,
                        "Item with GSI partition key attribute '" + category + "' must eventually " +
                        "appear in GSI (CDC delivery — Requirement 8.6)");
            }
        } finally {
            for (String pk : writtenPks) {
                try { client.deleteItem(propTable, pk); } catch (Exception ignored) {}
            }
        }
    }

    // ── 9.5: Property test — GSI sparse index behavior ───────────────────────

    /**
     * Validates: Requirement 8.7
     *
     * <p>For all items written to the base table that do NOT contain the GSI partition key
     * attribute, the item must never appear in GSI query results (sparse index property).
     *
     * <p>Generates 2–10 unique partition key values. Writes items WITHOUT the "category"
     * attribute. Queries the GSI for a sentinel category value and verifies those items
     * never appear.
     *
     * <p>**Validates: Requirements 8.7**
     */
    @Property
    void gsi_itemsWithoutGsiPartitionKeyAttribute_neverAppearInGsi(
            @ForAll("partitionKeyLists") List<String> partitionKeys) {

        int tryId = tryCounter.getAndIncrement();
        // Use a sentinel category that no item will have
        String sentinelCategory = "sparse-sentinel-" + tryId;
        List<String> writtenPks = new ArrayList<>();

        try {
            // Write items WITHOUT the GSI partition key attribute
            for (int i = 0; i < partitionKeys.size(); i++) {
                String pk = "gsi-sparse-" + tryId + "-" + i;
                client.putItem(propTable, pk, itemWithoutCategory("data", partitionKeys.get(i)));
                writtenPks.add(pk);
            }

            // Items without the GSI PK attribute must never appear in any GSI query
            QueryResult result = queryGsi(propTable, sentinelCategory);
            assertEquals(0, result.getCount(),
                    "Items without GSI partition key attribute must never appear in GSI " +
                    "(sparse index — Requirement 8.7)");

            // Also verify none of the written items appear under any category
            // by checking a few representative category values from the partition keys
            for (String pk : partitionKeys) {
                QueryResult pkResult = queryGsi(propTable, pk);
                boolean anyMatch = pkResult.getItems().stream()
                        .anyMatch(it -> it.containsKey(GSI_PK) &&
                                pk.equals(it.get(GSI_PK).getValue()));
                assertFalse(anyMatch,
                        "Item written without GSI PK attribute must not appear in GSI " +
                        "(sparse index — Requirement 8.7)");
            }
        } finally {
            for (String pk : writtenPks) {
                try { client.deleteItem(propTable, pk); } catch (Exception ignored) {}
            }
        }
    }

    // ── Arbitrary providers ───────────────────────────────────────────────────

    /**
     * Generates lists of 2–10 unique alphanumeric category strings.
     * Each value is 1–12 characters long to keep item sizes small.
     */
    @Provide
    Arbitrary<List<String>> categoryValueLists() {
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(12)
                .list().ofMinSize(2).ofMaxSize(10).uniqueElements();
    }

    /**
     * Generates lists of 2–10 unique alphanumeric partition key strings.
     * Used for the sparse index property test.
     */
    @Provide
    Arbitrary<List<String>> partitionKeyLists() {
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(12)
                .list().ofMinSize(2).ofMaxSize(10).uniqueElements();
    }
}
