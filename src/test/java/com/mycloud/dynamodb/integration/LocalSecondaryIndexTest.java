package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.api.TableDescription;
import com.mycloud.dynamodb.exception.ItemCollectionSizeLimitExceededException;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.ProjectionType;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.TableStatus;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Local Secondary Index (LSI) integration tests.
 *
 * <p>Validates LSI behavior end-to-end through the full stack:
 * Java Control Plane → GAC → MetadataService → WritePipeline/ReadPipeline
 * → GrpcStorageNodeAdapter → C++ StorageNode running as a finch container.
 *
 * <p>LSI tables require BOTH a partition key AND a sort key on the base table.
 * LSI adds an alternate sort key on the same partition key, supporting strong
 * consistency (ConsistentRead=true) unlike GSIs.
 *
 * <p>Validates: Requirements 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LocalSecondaryIndexTest extends BasePropertyTest {

    private static final String ACCOUNT    = "test-account";
    private static final String REGION     = "us-east-1";
    private static final String PK_ATTR    = "pk";
    private static final String SK_ATTR    = "sk";
    private static final String LSI_SK     = "lsiSk";
    private static final String INDEX_NAME = "lsiSk-index";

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
            propTable = createLsiTable("lsi-prop", ProjectionType.ALL);
        }
        // Renew leader lease to prevent expiry during long property runs
        cluster.context().leaderElectionService()
                .getCurrentLeader("rg-0")
                .ifPresent(leaderId ->
                        cluster.context().leaderElectionService().renewLease("rg-0", leaderId));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * Creates a composite-key table with a single LSI and waits for ACTIVE.
     * LSI tables require both pk and sk on the base table.
     */
    private String createLsiTable(String prefix, ProjectionType projectionType) {
        String name = uniqueTableName(prefix);
        LSIDefinition lsi = new LSIDefinition(
                INDEX_NAME,
                new AttributeDefinition(LSI_SK, AttributeType.STRING),
                projectionType,
                List.of());
        client.createTable(new CreateTableRequest(
                ACCOUNT, REGION, name,
                new KeySchema(
                        new AttributeDefinition(PK_ATTR, AttributeType.STRING),
                        new AttributeDefinition(SK_ATTR, AttributeType.STRING)),
                new ProvisionedThroughput(10L, 10L),
                List.of(lsi),
                List.of(),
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

    private void sleep(long ms) {
        try { Thread.sleep(ms); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }
    }

    private AttributeValue str(String value) {
        return new AttributeValue(AttributeType.STRING, value);
    }

    /**
     * Builds an item map with sk, lsiSk, and optional extra attributes.
     * The client.putItem extracts "sk" from the map automatically.
     */
    private Map<String, AttributeValue> item(String sk, String lsiSkValue, String... extraKV) {
        Map<String, AttributeValue> m = new HashMap<>();
        m.put(SK_ATTR, str(sk));
        m.put(LSI_SK, str(lsiSkValue));
        for (int i = 0; i + 1 < extraKV.length; i += 2) {
            m.put(extraKV[i], str(extraKV[i + 1]));
        }
        return m;
    }

    /**
     * Queries the LSI for a given partition key and LSI sort key value
     * using ConsistentRead=true (LSI supports strong consistency).
     */
    private QueryResult queryLsi(String tableName, String pk, String lsiSkValue) {
        Map<String, AttributeValue> exprVals = new HashMap<>();
        exprVals.put(":pk", str(pk));
        exprVals.put(":lsiSk", str(lsiSkValue));
        return client.query(new QueryRequest(
                tableName, pk,
                "pk = :pk AND lsiSk = :lsiSk",
                exprVals,
                true, null, INDEX_NAME, null));
    }

    // ── 8.1: LSI creation and query tests ────────────────────────────────────

    /**
     * Validates: Requirement 7.1
     * Table created with an LSI must return the correct LSI definition in DescribeTable.
     */
    @Test
    void createTable_withLsi_returnsCorrectLsiDefinitionInDescribeTable() {
        String table = createLsiTable("lsi-describe", ProjectionType.ALL);

        TableDescription desc = client.describeTable(ACCOUNT, REGION, table);

        assertNotNull(desc.getLocalSecondaryIndexes(), "LSI list must not be null");
        assertEquals(1, desc.getLocalSecondaryIndexes().size(),
                "DescribeTable must return exactly one LSI");

        LSIDefinition returned = desc.getLocalSecondaryIndexes().get(0);
        assertEquals(INDEX_NAME, returned.getIndexName(),
                "LSI index name must match");
        assertEquals(LSI_SK, returned.getSortKey().getAttributeName(),
                "LSI sort key attribute name must match");
        assertEquals(AttributeType.STRING, returned.getSortKey().getAttributeType(),
                "LSI sort key attribute type must be STRING");
        assertEquals(ProjectionType.ALL, returned.getProjectionType(),
                "LSI projection type must be ALL");
    }

    /**
     * Validates: Requirement 7.2
     * PutItem on the base table must be immediately reflected in an LSI query
     * with ConsistentRead=true.
     */
    @Test
    void putItem_onBaseTable_immediatelyReflectedInLsiQuery_withConsistentRead() {
        String table = createLsiTable("lsi-put", ProjectionType.ALL);
        String pk = "customer-001";

        client.putItem(table, pk, item("order-001", "2024-01-15", "amount", "100"));

        QueryResult result = queryLsi(table, pk, "2024-01-15");

        assertEquals(1, result.getCount(),
                "PutItem must be immediately visible in LSI query with ConsistentRead=true");
        Map<String, AttributeValue> found = result.getItems().get(0);
        assertEquals("order-001", found.get(SK_ATTR).getValue(),
                "Returned item must have the correct base table sort key");
        assertEquals("2024-01-15", found.get(LSI_SK).getValue(),
                "Returned item must have the correct LSI sort key value");
        assertEquals("100", found.get("amount").getValue(),
                "Returned item must include non-key attributes (ALL projection)");
    }

    /**
     * Validates: Requirement 7.3
     * DeleteItem on the base table must remove the item from LSI query results.
     */
    @Test
    void deleteItem_onBaseTable_removesItemFromLsiQueryResults() {
        String table = createLsiTable("lsi-delete", ProjectionType.ALL);
        String pk = "customer-002";

        client.putItem(table, pk, item("order-002", "2024-02-20", "amount", "200"));

        // Verify item is visible in LSI before deletion
        assertEquals(1, queryLsi(table, pk, "2024-02-20").getCount(),
                "Item must be visible in LSI before deletion");

        client.deleteItem(table, pk, "order-002");

        QueryResult afterDelete = queryLsi(table, pk, "2024-02-20");
        assertEquals(0, afterDelete.getCount(),
                "DeleteItem on base table must remove item from LSI query results");
    }

    // ── 8.2: LSI consistency and projection tests ─────────────────────────────

    /**
     * Validates: Requirement 7.4
     * LSI query with ConsistentRead=true must return the current base table state.
     */
    @Test
    void lsiQuery_withConsistentRead_returnsCurrentBaseTableState() {
        String table = createLsiTable("lsi-consistent", ProjectionType.ALL);
        String pk = "customer-003";

        // Write initial item
        client.putItem(table, pk, item("order-003", "2024-03-01", "status", "pending"));

        // Overwrite with updated lsiSk value — simulates a base table update
        client.putItem(table, pk, item("order-003", "2024-03-15", "status", "shipped"));

        // Old LSI SK value must no longer be visible
        QueryResult oldResult = queryLsi(table, pk, "2024-03-01");
        assertEquals(0, oldResult.getCount(),
                "Old LSI SK value must not appear after base table update");

        // New LSI SK value must be visible with strong consistency
        QueryResult newResult = queryLsi(table, pk, "2024-03-15");
        assertEquals(1, newResult.getCount(),
                "LSI query with ConsistentRead=true must reflect current base table state");
        assertEquals("shipped", newResult.getItems().get(0).get("status").getValue(),
                "Returned item must have the latest attribute values");
    }

    /**
     * Validates: Requirement 7.5
     * LSI query with KEYS_ONLY projection must return only key attributes
     * (pk, sk, lsiSk) and no extra attributes.
     */
    @Test
    void lsiQuery_withKeysOnlyProjection_returnsOnlyKeyAttributes() {
        String table = createLsiTable("lsi-keys-only", ProjectionType.KEYS_ONLY);
        String pk = "customer-004";

        client.putItem(table, pk, item("order-004", "2024-04-10", "amount", "300", "note", "urgent"));

        QueryResult result = queryLsi(table, pk, "2024-04-10");

        assertEquals(1, result.getCount(), "KEYS_ONLY query must return one item");
        Map<String, AttributeValue> returned = result.getItems().get(0);

        assertTrue(returned.containsKey(PK_ATTR),
                "KEYS_ONLY projection must include partition key");
        assertTrue(returned.containsKey(SK_ATTR),
                "KEYS_ONLY projection must include base table sort key");
        assertTrue(returned.containsKey(LSI_SK),
                "KEYS_ONLY projection must include LSI sort key");
        assertFalse(returned.containsKey("amount"),
                "KEYS_ONLY projection must NOT include non-key attribute 'amount'");
        assertFalse(returned.containsKey("note"),
                "KEYS_ONLY projection must NOT include non-key attribute 'note'");
    }

    /**
     * Validates: Requirement 7.6
     * Write exceeding 10GB item collection limit must return ItemCollectionSizeLimitExceededException.
     *
     * <p>The 10GB limit is enforced by the storage layer based on the total size of all items
     * sharing the same partition key. In the integration test environment, we cannot actually
     * write 10GB of data, so this test documents the expected exception contract.
     * The unit-level enforcement is validated in IndexManagerLSITest with a small limit override.
     */
    @Test
    @Disabled("Requires 10GB data — integration environment constraint: " +
              "the storage layer enforces this limit based on total item collection size per partition key. " +
              "Unit-level coverage exists in IndexManagerLSITest#onItemChanged_throwsItemCollectionSizeLimitExceededException_whenOver10GB")
    void write_exceedingItemCollectionSizeLimit_throwsItemCollectionSizeLimitExceededException() {
        String table = createLsiTable("lsi-size-limit", ProjectionType.ALL);
        String pk = "customer-overflow";

        // In a real environment, writing enough items to exceed 10GB per partition key
        // would trigger ItemCollectionSizeLimitExceededException from the storage layer.
        assertThrows(ItemCollectionSizeLimitExceededException.class,
                () -> client.putItem(table, pk, item("order-overflow", "2024-01-01")),
                "Write exceeding 10GB item collection limit must throw ItemCollectionSizeLimitExceededException");
    }

    // ── 8.3: Property test — LSI index completeness ───────────────────────────

    /**
     * Validates: Requirement 7.7
     *
     * <p>For all items written to the base table, the item must be queryable via
     * the LSI using its LSI sort key value (index completeness property).
     *
     * <p>Generates 2–10 unique LSI sort key values, writes one item per value,
     * then queries via LSI for each value and verifies the item is found.
     *
     * <p>**Validates: Requirements 7.7**
     */
    @Property
    void lsi_allItemsWrittenToBaseTable_areQueryableViaLsi(
            @ForAll("lsiSortKeyLists") List<String> lsiSortKeys) {

        String pk = "lsi-prop-" + tryCounter.getAndIncrement();

        List<String> writtenSks = new ArrayList<>();
        try {
            // Write one item per unique LSI sort key value
            for (int i = 0; i < lsiSortKeys.size(); i++) {
                String sk = "order-" + i;
                String lsiSkValue = lsiSortKeys.get(i);
                client.putItem(propTable, pk, item(sk, lsiSkValue, "idx", String.valueOf(i)));
                writtenSks.add(sk);
            }

            // Verify every item is queryable via LSI using its LSI sort key value
            for (int i = 0; i < lsiSortKeys.size(); i++) {
                String lsiSkValue = lsiSortKeys.get(i);
                QueryResult result = queryLsi(propTable, pk, lsiSkValue);

                assertTrue(result.getCount() >= 1,
                        "Item with LSI sort key '" + lsiSkValue + "' must be queryable via LSI " +
                        "(index completeness property — Requirement 7.7)");

                boolean found = result.getItems().stream()
                        .anyMatch(it -> lsiSkValue.equals(it.get(LSI_SK).getValue()));
                assertTrue(found,
                        "LSI query result must contain item with LSI sort key value '" + lsiSkValue + "'");
            }
        } finally {
            // Clean up all written items to keep the shared table small
            for (String sk : writtenSks) {
                try { client.deleteItem(propTable, pk, sk); } catch (Exception ignored) {}
            }
        }
    }

    // ── Arbitrary providers ───────────────────────────────────────────────────

    /**
     * Generates lists of 2–10 unique alphanumeric LSI sort key strings.
     * Each value is 1–12 characters long to keep item sizes small.
     */
    @Provide
    Arbitrary<List<String>> lsiSortKeyLists() {
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(12)
                .list().ofMinSize(2).ofMaxSize(10).uniqueElements();
    }
}
