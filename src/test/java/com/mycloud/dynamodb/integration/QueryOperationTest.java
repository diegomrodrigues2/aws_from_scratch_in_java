package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Query operation integration tests.
 *
 * <p>Validates Query operations end-to-end through the full stack:
 * Java Control Plane → GAC → MetadataService → ReadPipeline
 * → GrpcStorageNodeAdapter → C++ StorageNode running as a finch container.
 *
 * <p>Validates: Requirements 4.1, 4.2, 4.3, 4.4, 4.5, 4.6, 4.7
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class QueryOperationTest extends BasePropertyTest {

    private static final String ACCOUNT = "test-account";
    private static final String REGION  = "us-east-1";

    /** Shared composite table reused across property test tries. */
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
            propTable = createCompositeTable("query-prop");
        }
        // Renew leader lease to prevent expiry during long property runs
        cluster.context().leaderElectionService()
                .getCurrentLeader("rg-0")
                .ifPresent(leaderId ->
                        cluster.context().leaderElectionService().renewLease("rg-0", leaderId));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Creates a composite-key table (pk + sk) and waits for ACTIVE. */
    private String createCompositeTable(String prefix) {
        String name = uniqueTableName(prefix);
        client.createTable(new CreateTableRequest(
                ACCOUNT, REGION, name,
                new KeySchema(
                        new AttributeDefinition("pk", AttributeType.STRING),
                        new AttributeDefinition("sk", AttributeType.STRING)),
                new ProvisionedThroughput(10L, 10L),
                new ArrayList<>(), new ArrayList<>(), null));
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
            throw new RuntimeException("Interrupted while waiting", e);
        }
    }

    /** Builds an AttributeValue for a STRING type. */
    private AttributeValue str(String value) {
        return new AttributeValue(AttributeType.STRING, value);
    }

    /** Builds an item map with sk + optional extra attributes. */
    private Map<String, AttributeValue> itemWith(String sk, String... extraKV) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("sk", str(sk));
        for (int i = 0; i + 1 < extraKV.length; i += 2) {
            item.put(extraKV[i], str(extraKV[i + 1]));
        }
        return item;
    }

    /**
     * Executes a full partition scan (no sort key bounds) with consistentRead=true.
     * Uses :startKey="" so ReadPipeline.buildSortKeyRange() starts from the
     * beginning of the sort key space (empty string is lexicographically first).
     */
    private QueryResult queryByPk(String tableName, String pk) {
        Map<String, AttributeValue> exprVals = new HashMap<>();
        exprVals.put(":pk", str(pk));
        exprVals.put(":startKey", str(""));
        return client.query(new QueryRequest(
                tableName, pk,
                "pk = :pk",
                exprVals,
                true, null, null, null));
    }

    /**
     * Executes a BETWEEN range query using :startKey/:endKey — the keys that
     * ReadPipeline.buildSortKeyRange() looks for.
     */
    private QueryResult queryBetween(String tableName, String pk, String start, String end) {
        Map<String, AttributeValue> exprVals = new HashMap<>();
        exprVals.put(":pk", str(pk));
        exprVals.put(":startKey", str(start));
        exprVals.put(":endKey", str(end));
        return client.query(new QueryRequest(
                tableName, pk,
                "pk = :pk AND sk BETWEEN :startKey AND :endKey",
                exprVals,
                true, null, null, null));
    }

    // ── 5.1: Basic Query tests ────────────────────────────────────────────────

    /**
     * Validates: Requirement 4.1
     * Query with PartitionKey only returns all items ordered by SortKey ascending.
     */
    @Test
    void query_withPartitionKeyOnly_returnsAllItemsOrderedBySortKeyAscending() {
        String table = createCompositeTable("query-basic");
        String pk = "user-order-test";

        // Insert items in non-alphabetical order
        client.putItem(table, pk, itemWith("c-item", "color", "blue"));
        client.putItem(table, pk, itemWith("a-item", "color", "red"));
        client.putItem(table, pk, itemWith("b-item", "color", "green"));

        QueryResult result = queryByPk(table, pk);

        assertEquals(3, result.getCount(), "Query must return all 3 items under the partition key");

        List<String> sortKeys = result.getItems().stream()
                .map(item -> (String) item.get("sk").getValue())
                .collect(Collectors.toList());

        assertEquals(List.of("a-item", "b-item", "c-item"), sortKeys,
                "Query must return items ordered by SortKey ascending");
    }

    /**
     * Validates: Requirement 4.4
     * Query with a PartitionKey that has no items returns an empty result without error.
     */
    @Test
    void query_withEmptyPartitionKey_returnsEmptyResult() {
        String table = createCompositeTable("query-empty");

        QueryResult result = queryByPk(table, "nonexistent-pk");

        assertNotNull(result, "Query must return a result object, not null");
        assertEquals(0, result.getCount(), "Query on empty partition must return 0 items");
        assertTrue(result.getItems().isEmpty(), "Query on empty partition must return empty list");
    }

    /**
     * Validates: Requirement 4.5
     * Query with ProjectionExpression returns only the projected attributes in each item.
     */
    @Test
    void query_withProjectionExpression_returnsOnlyProjectedAttributes() {
        String table = createCompositeTable("query-proj");
        String pk = "user-proj-test";

        client.putItem(table, pk, itemWith("sk-1", "color", "red", "size", "large", "weight", "heavy"));
        client.putItem(table, pk, itemWith("sk-2", "color", "blue", "size", "small", "weight", "light"));

        Map<String, AttributeValue> exprVals = new HashMap<>();
        exprVals.put(":pk", str(pk));
        exprVals.put(":startKey", str(""));

        QueryResult result = client.query(new QueryRequest(
                table, pk,
                "pk = :pk",
                exprVals,
                true, "pk,color", null, null));

        assertEquals(2, result.getCount(), "Query must return 2 items");
        for (Map<String, AttributeValue> item : result.getItems()) {
            assertTrue(item.containsKey("color"),
                    "Projected attribute 'color' must be present");
            assertFalse(item.containsKey("size"),
                    "Non-projected attribute 'size' must be absent");
            assertFalse(item.containsKey("weight"),
                    "Non-projected attribute 'weight' must be absent");
        }
    }

    // ── 5.2: Query with SortKey conditions ────────────────────────────────────

    /**
     * Validates: Requirement 4.2
     * Query with begins-with condition returns only items whose SortKey starts with the prefix.
     *
     * <p>ReadPipeline.buildSortKeyRange() uses :startKey/:endKey for range bounds.
     * For begins-with("apple"), we scan [apple, apple\uFFFF] — the high surrogate
     * acts as an upper bound that is lexicographically after all "apple*" strings.
     */
    @Test
    void query_withBeginsWithCondition_returnsMatchingItems() {
        String table = createCompositeTable("query-begins");
        String pk = "user-begins-test";

        client.putItem(table, pk, itemWith("apple-1"));
        client.putItem(table, pk, itemWith("apple-2"));
        client.putItem(table, pk, itemWith("banana-1"));
        client.putItem(table, pk, itemWith("cherry-1"));

        // begins_with("apple") → range [apple, apple\uFFFF]
        QueryResult result = queryBetween(table, pk, "apple", "apple\uFFFF");

        assertEquals(2, result.getCount(),
                "begins_with query must return only items matching the prefix");

        List<String> sortKeys = result.getItems().stream()
                .map(item -> (String) item.get("sk").getValue())
                .collect(Collectors.toList());

        assertTrue(sortKeys.stream().allMatch(sk -> sk.startsWith("apple")),
                "All returned items must have SortKey starting with 'apple'");
    }

    /**
     * Validates: Requirement 4.3
     * Query with between condition returns only items within the inclusive range,
     * ordered by SortKey ascending.
     */
    @Test
    void query_withBetweenCondition_returnsItemsInInclusiveRange() {
        String table = createCompositeTable("query-between");
        String pk = "user-between-test";

        client.putItem(table, pk, itemWith("aaa"));
        client.putItem(table, pk, itemWith("bbb"));
        client.putItem(table, pk, itemWith("ccc"));
        client.putItem(table, pk, itemWith("ddd"));
        client.putItem(table, pk, itemWith("eee"));

        QueryResult result = queryBetween(table, pk, "bbb", "ddd");

        assertEquals(3, result.getCount(),
                "BETWEEN query must return 3 items (bbb, ccc, ddd — inclusive range)");

        List<String> sortKeys = result.getItems().stream()
                .map(item -> (String) item.get("sk").getValue())
                .collect(Collectors.toList());

        assertEquals(List.of("bbb", "ccc", "ddd"), sortKeys,
                "BETWEEN query must return items in ascending SortKey order within the range");
    }

    // ── 5.3: Property test — Query order-independence ─────────────────────────

    /**
     * Validates: Requirement 4.6
     *
     * <p>For all sets of items inserted under the same PartitionKey in random order,
     * Query must return exactly the same set of items regardless of insertion order.
     *
     * <p>**Validates: Requirements 4.6**
     */
    @Property
    void query_insertInRandomOrder_returnsSameSet(@ForAll("sortKeyLists") List<String> sortKeys) {
        String pk = "q" + tryCounter.getAndIncrement();

        // Insert items in shuffled order
        List<String> shuffled = new ArrayList<>(sortKeys);
        Collections.shuffle(shuffled);
        for (String sk : shuffled) {
            client.putItem(propTable, pk, itemWith(sk));
        }

        try {
            QueryResult result = queryByPk(propTable, pk);

            assertEquals(sortKeys.size(), result.getCount(),
                    "Query must return all inserted items regardless of insertion order");

            List<String> returnedSortKeys = result.getItems().stream()
                    .map(item -> (String) item.get("sk").getValue())
                    .sorted()
                    .collect(Collectors.toList());

            List<String> expectedSortKeys = new ArrayList<>(sortKeys);
            Collections.sort(expectedSortKeys);

            assertEquals(expectedSortKeys, returnedSortKeys,
                    "Query must return the same set of items regardless of insertion order");
        } finally {
            // Clean up all inserted items to keep the B-Tree small
            for (String sk : sortKeys) {
                client.deleteItem(propTable, pk, sk);
            }
        }
    }

    // ── 5.4: Property test — Query range metamorphic property ─────────────────

    /**
     * Validates: Requirement 4.7
     *
     * <p>For all SortKeyRange values, the count of items returned by a range Query
     * must be less than or equal to the total count of items under that PartitionKey.
     *
     * <p>**Validates: Requirements 4.7**
     */
    @Property
    void query_rangeCount_isLessThanOrEqualToTotalCount(@ForAll("sortKeyLists") List<String> sortKeys) {
        String pk = "r" + tryCounter.getAndIncrement();

        // Insert all items
        for (String sk : sortKeys) {
            client.putItem(propTable, pk, itemWith(sk));
        }

        try {
            // Total count — query all items under this pk
            QueryResult totalResult = queryByPk(propTable, pk);
            int totalCount = totalResult.getCount();

            // Range query using first half of sort keys as bounds
            List<String> sorted = new ArrayList<>(sortKeys);
            Collections.sort(sorted);

            String rangeStart = sorted.get(0);
            String rangeEnd   = sorted.get(sorted.size() / 2);

            QueryResult rangeResult = queryBetween(propTable, pk, rangeStart, rangeEnd);

            assertTrue(rangeResult.getCount() <= totalCount,
                    "Range query count (" + rangeResult.getCount() +
                    ") must be ≤ total count (" + totalCount + ") under the same PartitionKey");
        } finally {
            for (String sk : sortKeys) {
                client.deleteItem(propTable, pk, sk);
            }
        }
    }

    // ── Arbitrary providers ───────────────────────────────────────────────────

    /**
     * Generates lists of unique alpha sort key strings for property tests.
     * Minimum 2, maximum 10 elements; each 1–8 characters long.
     */
    @Provide
    Arbitrary<List<String>> sortKeyLists() {
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(8)
                .list().ofMinSize(2).ofMaxSize(10).uniqueElements();
    }
}
