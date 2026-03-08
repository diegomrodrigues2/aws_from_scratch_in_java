package com.mycloud.dynamodb.index;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.consensus.LeaderElectionService;
import com.mycloud.dynamodb.exception.ItemCollectionSizeLimitExceededException;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.ProjectionType;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaRole;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.pipeline.PartitionContext;
import com.mycloud.dynamodb.pipeline.ReadPipeline;
import com.mycloud.dynamodb.pipeline.WritePipeline;
import com.mycloud.dynamodb.repository.InMemoryReplicationGroupRepository;
import com.mycloud.dynamodb.storage.MockStorageNodeAdapter;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link IndexManager} — LSI functionality.
 *
 * <p>Validates Requirements 10.1, 10.3, 10.6, 10.7, 10.8, 10.9.
 */
class IndexManagerLSITest {

    private static final String TABLE_ID   = "table-orders";
    private static final String GROUP_ID   = "rg-1";
    private static final String PARTITION_ID = "p-1";

    // Primary key attribute names used across tests
    private static final String PK_ATTR  = "customerId";
    private static final String SK_ATTR  = "orderId";
    private static final String LSI_SK   = "orderDate";
    private static final String INDEX_NAME = "orderDate-index";

    private MockStorageNodeAdapter leader;
    private MockStorageNodeAdapter follower1;
    private MockStorageNodeAdapter follower2;

    private WritePipeline writePipeline;
    private ReadPipeline readPipeline;
    private PartitionContext partitionContext;
    private LeaderElectionService leaderElectionService;

    private IndexManager indexManager;

    @BeforeEach
    void setUp() {
        leader    = new MockStorageNodeAdapter("node-leader",    "az-1");
        follower1 = new MockStorageNodeAdapter("node-follower-1","az-2");
        follower2 = new MockStorageNodeAdapter("node-follower-2","az-3");

        List<StorageNodeAdapter> replicas = List.of(leader, follower1, follower2);

        InMemoryReplicationGroupRepository groupRepo = new InMemoryReplicationGroupRepository();
        groupRepo.save(buildReplicationGroup());

        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        MetadataService metadataService = new MetadataService(serviceRegistry);

        leaderElectionService = new LeaderElectionService(groupRepo, lockManager, metadataService);
        leaderElectionService.electLeader(GROUP_ID);

        writePipeline = new WritePipeline();
        readPipeline  = new ReadPipeline(leaderElectionService);
        partitionContext = new PartitionContext(PARTITION_ID, GROUP_ID, "replica-leader", replicas);

        indexManager = new IndexManager(writePipeline, readPipeline, partitionContext);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private ReplicationGroup buildReplicationGroup() {
        Replica r0 = new Replica("replica-leader",    "node-leader",    "az-1",
                ReplicaRole.LEADER,   ReplicaStatus.HEALTHY, 100L);
        Replica r1 = new Replica("replica-follower-1","node-follower-1","az-2",
                ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 90L);
        Replica r2 = new Replica("replica-follower-2","node-follower-2","az-3",
                ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 80L);
        return new ReplicationGroup(GROUP_ID, PARTITION_ID,
                List.of(r0, r1, r2), "replica-leader", 1L);
    }

    private LSIDefinition lsiAllProjection() {
        return new LSIDefinition(INDEX_NAME,
                new AttributeDefinition(LSI_SK, AttributeType.STRING),
                ProjectionType.ALL,
                Collections.emptyList());
    }

    private LSIDefinition lsiKeysOnlyProjection() {
        return new LSIDefinition(INDEX_NAME,
                new AttributeDefinition(LSI_SK, AttributeType.STRING),
                ProjectionType.KEYS_ONLY,
                Collections.emptyList());
    }

    private LSIDefinition lsiIncludeProjection(List<String> nonKeyAttrs) {
        return new LSIDefinition(INDEX_NAME,
                new AttributeDefinition(LSI_SK, AttributeType.STRING),
                ProjectionType.INCLUDE,
                nonKeyAttrs);
    }

    private Map<String, AttributeValue> item(String pk, String sk, String lsiSk, String name) {
        return Map.of(
                PK_ATTR, new AttributeValue(AttributeType.STRING, pk),
                SK_ATTR, new AttributeValue(AttributeType.STRING, sk),
                LSI_SK,  new AttributeValue(AttributeType.STRING, lsiSk),
                "name",  new AttributeValue(AttributeType.STRING, name)
        );
    }

    private ItemChangeEvent putEvent(String pk, String sk, Map<String, AttributeValue> newItem) {
        return new ItemChangeEvent(TABLE_ID, pk, sk, null, newItem, OperationType.PUT_ITEM);
    }

    private ItemChangeEvent deleteEvent(String pk, String sk, Map<String, AttributeValue> oldItem) {
        return new ItemChangeEvent(TABLE_ID, pk, sk, oldItem, null, OperationType.DELETE_ITEM);
    }

    private QueryResult queryIndex(String pk) {
        QueryRequest req = new QueryRequest(TABLE_ID, pk,
                "pk = :pk", Collections.emptyMap(),
                false, null, INDEX_NAME, null);
        return indexManager.queryIndex(TABLE_ID, INDEX_NAME, req);
    }

    private QueryResult queryIndexForSk(String pk, String lsiSkValue) {
        QueryRequest req = new QueryRequest(TABLE_ID, pk,
                "pk = :pk AND lsiSk = :lsiSk",
                Map.of(":lsiSk", new AttributeValue(AttributeType.STRING, lsiSkValue)),
                false, null, INDEX_NAME, null);
        return indexManager.queryIndex(TABLE_ID, INDEX_NAME, req);
    }

    // ── Test 1: createLSI registers definition ────────────────────────────────

    /**
     * Req 10.1 — createLocalSecondaryIndex registers the LSI definition.
     */
    @Test
    void createLSI_registersDefinition() {
        LSIDefinition lsi = lsiAllProjection();

        indexManager.createLocalSecondaryIndex(TABLE_ID, lsi);

        List<LSIDefinition> defs = indexManager.getLsiDefinitions(TABLE_ID);
        assertEquals(1, defs.size());
        assertEquals(lsi, defs.get(0));
    }

    // ── Test 2: ALL projection stores all attributes ──────────────────────────

    /**
     * Req 10.5 — ALL projection stores every attribute of the item.
     */
    @Test
    void createLSI_withProjectionAll_storesAllAttributes() {
        indexManager.createLocalSecondaryIndex(TABLE_ID, lsiAllProjection());

        Map<String, AttributeValue> newItem = item("cust#1", "order#1", "2024-01-15", "Alice");
        indexManager.onItemChanged(putEvent("cust#1", "order#1", newItem));

        QueryResult result = queryIndex("cust#1");

        assertEquals(1, result.getCount());
        Map<String, AttributeValue> stored = result.getItems().get(0);
        assertTrue(stored.containsKey(PK_ATTR), "ALL projection must include PK");
        assertTrue(stored.containsKey(SK_ATTR),  "ALL projection must include SK");
        assertTrue(stored.containsKey(LSI_SK),   "ALL projection must include LSI SK");
        assertTrue(stored.containsKey("name"),   "ALL projection must include non-key attribute");
    }

    // ── Test 3: KEYS_ONLY projection stores only key attributes ──────────────

    /**
     * Req 10.5 — KEYS_ONLY projection stores only PK, table SK and LSI SK.
     */
    @Test
    void createLSI_withProjectionKeysOnly_storesOnlyKeys() {
        indexManager.createLocalSecondaryIndex(TABLE_ID, lsiKeysOnlyProjection());

        Map<String, AttributeValue> newItem = item("cust#2", "order#2", "2024-02-10", "Bob");
        indexManager.onItemChanged(putEvent("cust#2", "order#2", newItem));

        QueryResult result = queryIndex("cust#2");

        assertEquals(1, result.getCount());
        Map<String, AttributeValue> stored = result.getItems().get(0);
        assertTrue(stored.containsKey(PK_ATTR),   "KEYS_ONLY must include PK");
        assertTrue(stored.containsKey(SK_ATTR),    "KEYS_ONLY must include table SK");
        assertTrue(stored.containsKey(LSI_SK),     "KEYS_ONLY must include LSI SK");
        assertFalse(stored.containsKey("name"),    "KEYS_ONLY must NOT include non-key attribute");
    }

    // ── Test 4: INCLUDE projection stores specified attributes ────────────────

    /**
     * Req 10.5 — INCLUDE projection stores keys plus the listed non-key attributes.
     */
    @Test
    void createLSI_withProjectionInclude_storesSpecifiedAttributes() {
        indexManager.createLocalSecondaryIndex(TABLE_ID, lsiIncludeProjection(List.of("name")));

        Map<String, AttributeValue> newItem = Map.of(
                PK_ATTR, new AttributeValue(AttributeType.STRING, "cust#3"),
                SK_ATTR, new AttributeValue(AttributeType.STRING, "order#3"),
                LSI_SK,  new AttributeValue(AttributeType.STRING, "2024-03-05"),
                "name",  new AttributeValue(AttributeType.STRING, "Carol"),
                "total", new AttributeValue(AttributeType.NUMBER, 99.99)
        );
        indexManager.onItemChanged(putEvent("cust#3", "order#3", newItem));

        QueryResult result = queryIndex("cust#3");

        assertEquals(1, result.getCount());
        Map<String, AttributeValue> stored = result.getItems().get(0);
        assertTrue(stored.containsKey(PK_ATTR), "INCLUDE must contain PK");
        assertTrue(stored.containsKey(SK_ATTR),  "INCLUDE must contain table SK");
        assertTrue(stored.containsKey(LSI_SK),   "INCLUDE must contain LSI SK");
        assertTrue(stored.containsKey("name"),   "INCLUDE must contain listed non-key attr");
        assertFalse(stored.containsKey("total"), "INCLUDE must NOT contain unlisted attr");
    }

    // ── Test 5: onItemChanged updates LSI on PUT ──────────────────────────────

    /**
     * Req 10.3 — PUT event synchronously adds the item to the LSI.
     */
    @Test
    void onItemChanged_updatesLSI_onPut() {
        indexManager.createLocalSecondaryIndex(TABLE_ID, lsiAllProjection());

        Map<String, AttributeValue> newItem = item("cust#4", "order#4", "2024-04-01", "Dave");
        indexManager.onItemChanged(putEvent("cust#4", "order#4", newItem));

        QueryResult result = queryIndex("cust#4");

        assertEquals(1, result.getCount(), "PUT event must add item to LSI");
    }

    // ── Test 6: onItemChanged removes item from LSI on DELETE ─────────────────

    /**
     * Req 10.3 — DELETE event synchronously removes the item from the LSI.
     */
    @Test
    void onItemChanged_updatesLSI_onDelete() {
        indexManager.createLocalSecondaryIndex(TABLE_ID, lsiAllProjection());

        Map<String, AttributeValue> item = item("cust#5", "order#5", "2024-05-20", "Eve");
        indexManager.onItemChanged(putEvent("cust#5", "order#5", item));
        assertEquals(1, queryIndex("cust#5").getCount(), "Item must be present after PUT");

        indexManager.onItemChanged(deleteEvent("cust#5", "order#5", item));

        assertEquals(0, queryIndex("cust#5").getCount(), "DELETE event must remove item from LSI");
    }

    // ── Test 7: onItemChanged updates LSI on UPDATE (sort key change) ─────────

    /**
     * Req 10.3 — UPDATE replaces the old LSI entry with the new one, even when
     * the LSI sort key value changes.
     */
    @Test
    void onItemChanged_updatesLSI_onUpdate() {
        indexManager.createLocalSecondaryIndex(TABLE_ID, lsiAllProjection());

        Map<String, AttributeValue> oldItem = item("cust#6", "order#6", "old-date", "Frank");
        indexManager.onItemChanged(putEvent("cust#6", "order#6", oldItem));

        Map<String, AttributeValue> newItem = item("cust#6", "order#6", "new-date", "Frank");
        ItemChangeEvent updateEvent = new ItemChangeEvent(
                TABLE_ID, "cust#6", "order#6", oldItem, newItem, OperationType.PUT_ITEM);
        indexManager.onItemChanged(updateEvent);

        QueryResult foundNew = queryIndexForSk("cust#6", "new-date");
        assertEquals(1, foundNew.getCount(), "Updated item must be found under new LSI SK");

        QueryResult foundOld = queryIndexForSk("cust#6", "old-date");
        assertEquals(0, foundOld.getCount(), "Old LSI SK entry must be removed after update");
    }

    // ── Test 8: queryIndex returns items ordered by LSI sort key ascending ────

    /**
     * Req 10.6 — queryIndex returns items ordered by LSI sort key ascending.
     */
    @Test
    void queryIndex_returnsItemsOrderedByLSISortKey() {
        indexManager.createLocalSecondaryIndex(TABLE_ID, lsiAllProjection());

        String pk = "cust#7";
        indexManager.onItemChanged(putEvent(pk, "order#c", item(pk, "order#c", "2024-03-01", "C")));
        indexManager.onItemChanged(putEvent(pk, "order#a", item(pk, "order#a", "2024-01-01", "A")));
        indexManager.onItemChanged(putEvent(pk, "order#b", item(pk, "order#b", "2024-02-01", "B")));

        QueryResult result = queryIndex(pk);

        assertEquals(3, result.getCount());
        List<Map<String, AttributeValue>> items = result.getItems();
        assertEquals("2024-01-01", items.get(0).get(LSI_SK).getValue(), "First item must have earliest LSI SK");
        assertEquals("2024-02-01", items.get(1).get(LSI_SK).getValue(), "Second item must be in ascending order");
        assertEquals("2024-03-01", items.get(2).get(LSI_SK).getValue(), "Third item must have latest LSI SK");
    }

    // ── Test 9: createLSI throws ValidationException when limit exceeded ──────

    /**
     * Req 10.7 — at most 5 LSIs per table; the 6th creation must throw ValidationException.
     */
    @Test
    void createLSI_throwsValidationException_whenLimitExceeded() {
        for (int i = 1; i <= 5; i++) {
            LSIDefinition lsi = new LSIDefinition(
                    "index-" + i,
                    new AttributeDefinition("sk" + i, AttributeType.STRING),
                    ProjectionType.ALL,
                    Collections.emptyList());
            indexManager.createLocalSecondaryIndex(TABLE_ID, lsi);
        }

        LSIDefinition sixthLsi = new LSIDefinition(
                "index-6",
                new AttributeDefinition("sk6", AttributeType.STRING),
                ProjectionType.ALL,
                Collections.emptyList());

        assertThrows(ValidationException.class,
                () -> indexManager.createLocalSecondaryIndex(TABLE_ID, sixthLsi),
                "Creating a 6th LSI must throw ValidationException");
    }

    // ── Test 10: onItemChanged throws when item collection exceeds size limit ──

    /**
     * Req 10.8, 10.9 — writing an item that would push the item collection over
     * the configured limit must throw ItemCollectionSizeLimitExceededException.
     *
     * <p>Uses a custom IndexManager with a very small limit (100 bytes) so the
     * test does not need to allocate gigabytes of data.
     */
    @Test
    void onItemChanged_throwsItemCollectionSizeLimitExceededException_whenOver10GB() {
        // Use a tiny limit so we can trigger it with small test data
        IndexManager smallLimitManager = new IndexManager(
                writePipeline, readPipeline, partitionContext,
                IndexManager.DEFAULT_MAX_LSI_PER_TABLE, 100L);

        smallLimitManager.createLocalSecondaryIndex(TABLE_ID, lsiAllProjection());

        String pk = "cust#overflow";

        // Build an item whose attribute values are large enough to exceed 100 bytes
        String largeValue = "x".repeat(200);
        Map<String, AttributeValue> bigItem = Map.of(
                PK_ATTR, new AttributeValue(AttributeType.STRING, pk),
                SK_ATTR, new AttributeValue(AttributeType.STRING, "order#big"),
                LSI_SK,  new AttributeValue(AttributeType.STRING, "2024-06-01"),
                "payload", new AttributeValue(AttributeType.STRING, largeValue)
        );

        assertThrows(ItemCollectionSizeLimitExceededException.class,
                () -> smallLimitManager.onItemChanged(putEvent(pk, "order#big", bigItem)),
                "Exceeding item collection size limit must throw ItemCollectionSizeLimitExceededException");
    }
}
