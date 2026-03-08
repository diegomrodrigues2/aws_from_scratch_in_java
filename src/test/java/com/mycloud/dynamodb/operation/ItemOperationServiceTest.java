package com.mycloud.dynamodb.operation;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.api.DeleteItemRequest;
import com.mycloud.dynamodb.api.GetItemRequest;
import com.mycloud.dynamodb.api.GetItemResult;
import com.mycloud.dynamodb.api.PutItemRequest;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.consensus.LeaderElectionService;
import com.mycloud.dynamodb.exception.ConditionalCheckFailedException;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link ItemOperationService}.
 *
 * <p>Validates Requirements 9.1, 9.2, 9.3, 9.6, 9.7, 9.9, 9.10.
 */
class ItemOperationServiceTest {

    private static final String GROUP_ID = "rg-1";
    private static final String PARTITION_ID = "p-1";
    private static final String TABLE_ID = "table-1";

    private MockStorageNodeAdapter leaderAdapter;
    private MockStorageNodeAdapter follower1Adapter;
    private MockStorageNodeAdapter follower2Adapter;

    private LeaderElectionService leaderElectionService;
    private ItemOperationService service;

    @BeforeEach
    void setUp() {
        leaderAdapter = new MockStorageNodeAdapter("node-leader", "az-1");
        follower1Adapter = new MockStorageNodeAdapter("node-follower-1", "az-2");
        follower2Adapter = new MockStorageNodeAdapter("node-follower-2", "az-3");

        List<StorageNodeAdapter> replicas = List.of(leaderAdapter, follower1Adapter, follower2Adapter);

        InMemoryReplicationGroupRepository groupRepo = new InMemoryReplicationGroupRepository();
        groupRepo.save(buildReplicationGroup());

        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        MetadataService metadataService = new MetadataService(serviceRegistry);

        leaderElectionService = new LeaderElectionService(groupRepo, lockManager, metadataService);
        leaderElectionService.electLeader(GROUP_ID);

        WritePipeline writePipeline = new WritePipeline();
        ReadPipeline readPipeline = new ReadPipeline(leaderElectionService);
        PartitionContext partitionContext = new PartitionContext(PARTITION_ID, GROUP_ID, "replica-leader", replicas);

        service = new ItemOperationService(writePipeline, readPipeline, partitionContext);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private ReplicationGroup buildReplicationGroup() {
        Replica leader = new Replica("replica-leader", "node-leader", "az-1",
                ReplicaRole.LEADER, ReplicaStatus.HEALTHY, 100L);
        Replica follower1 = new Replica("replica-follower-1", "node-follower-1", "az-2",
                ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 90L);
        Replica follower2 = new Replica("replica-follower-2", "node-follower-2", "az-3",
                ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 80L);
        return new ReplicationGroup(GROUP_ID, PARTITION_ID,
                List.of(leader, follower1, follower2), "replica-leader", 1L);
    }

    private AttributeValue str(String value) {
        return new AttributeValue(AttributeType.STRING, value);
    }

    private Map<String, AttributeValue> item(String pk, String name) {
        Map<String, AttributeValue> attrs = new HashMap<>();
        attrs.put("pk", str(pk));
        attrs.put("name", str(name));
        return attrs;
    }

    private PutItemRequest putRequest(String pk, Map<String, AttributeValue> attrs) {
        return new PutItemRequest(TABLE_ID, pk, attrs, null);
    }

    private PutItemRequest putRequestWithCondition(String pk, Map<String, AttributeValue> attrs, String condition) {
        return new PutItemRequest(TABLE_ID, pk, attrs, condition);
    }

    private GetItemRequest getRequest(String pk) {
        return new GetItemRequest(TABLE_ID, pk, null, true, null);
    }

    private DeleteItemRequest deleteRequest(String pk) {
        return new DeleteItemRequest(TABLE_ID, pk, null, null);
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    /**
     * Req 9.1: PutItem stores an item; GetItem retrieves it with matching attributes.
     */
    @Test
    void putItem_storesItem_andGetItem_retrievesIt() {
        Map<String, AttributeValue> attrs = item("pk1", "Alice");
        service.putItem(putRequest("pk1", attrs));

        GetItemResult result = service.getItem(getRequest("pk1"));

        assertNotNull(result.getItem(), "Item should be found after put");
        assertEquals(str("Alice"), result.getItem().get("name"));
        assertEquals(str("pk1"), result.getItem().get("pk"));
    }

    /**
     * Req 9.1: PutItem with the same key replaces the existing item entirely.
     */
    @Test
    void putItem_replacesExistingItem() {
        service.putItem(putRequest("pk1", item("pk1", "Alice")));

        Map<String, AttributeValue> updatedAttrs = new HashMap<>();
        updatedAttrs.put("pk", str("pk1"));
        updatedAttrs.put("name", str("Bob"));
        updatedAttrs.put("email", str("bob@example.com"));
        service.putItem(putRequest("pk1", updatedAttrs));

        GetItemResult result = service.getItem(getRequest("pk1"));

        assertNotNull(result.getItem());
        assertEquals(str("Bob"), result.getItem().get("name"), "Name should be updated to Bob");
        assertEquals(str("bob@example.com"), result.getItem().get("email"), "Email should be present after replace");
    }

    /**
     * Req 9.2: GetItem for a non-existent key returns a result with null item.
     */
    @Test
    void getItem_returnsEmpty_forMissingItem() {
        GetItemResult result = service.getItem(getRequest("nonexistent-key"));

        assertNull(result.getItem(), "Missing item should return null item in result");
    }

    /**
     * Req 9.3: DeleteItem removes the item; subsequent GetItem returns empty.
     */
    @Test
    void deleteItem_removesItem() {
        service.putItem(putRequest("pk-delete", item("pk-delete", "ToDelete")));

        service.deleteItem(deleteRequest("pk-delete"));

        GetItemResult result = service.getItem(getRequest("pk-delete"));
        assertNull(result.getItem(), "Item should be absent after delete");
    }

    /**
     * Req 9.3: DeleteItem on a non-existent item is idempotent — no exception thrown.
     */
    @Test
    void deleteItem_isIdempotent() {
        assertDoesNotThrow(() -> service.deleteItem(deleteRequest("never-existed")),
                "Deleting a non-existent item must not throw");
    }

    /**
     * Req 9.6: ConditionalWrite with attribute_not_exists succeeds when item is absent.
     */
    @Test
    void conditionalWrite_attributeNotExists_succeedsWhenItemAbsent() {
        Map<String, AttributeValue> attrs = item("pk-cond-1", "Alice");
        PutItemRequest request = putRequestWithCondition("pk-cond-1", attrs, "attribute_not_exists(pk)");

        assertDoesNotThrow(() -> service.putItem(request),
                "attribute_not_exists should succeed when item does not exist");

        GetItemResult result = service.getItem(getRequest("pk-cond-1"));
        assertNotNull(result.getItem(), "Item should be stored after successful conditional put");
    }

    /**
     * Req 9.7: ConditionalWrite with attribute_not_exists fails when item already exists.
     */
    @Test
    void conditionalWrite_attributeNotExists_failsWhenItemExists() {
        service.putItem(putRequest("pk-cond-2", item("pk-cond-2", "Alice")));

        PutItemRequest request = putRequestWithCondition("pk-cond-2", item("pk-cond-2", "Bob"),
                "attribute_not_exists(pk)");

        assertThrows(ConditionalCheckFailedException.class, () -> service.putItem(request),
                "attribute_not_exists should fail when item already exists");
    }

    /**
     * Req 9.6: ConditionalWrite with attribute_exists succeeds when item is present.
     */
    @Test
    void conditionalWrite_attributeExists_succeedsWhenItemPresent() {
        service.putItem(putRequest("pk-cond-3", item("pk-cond-3", "Alice")));

        Map<String, AttributeValue> updatedAttrs = item("pk-cond-3", "Alice Updated");
        PutItemRequest request = putRequestWithCondition("pk-cond-3", updatedAttrs, "attribute_exists(pk)");

        assertDoesNotThrow(() -> service.putItem(request),
                "attribute_exists should succeed when item exists");
    }

    /**
     * Req 9.7: ConditionalWrite with attribute_exists fails when item is absent.
     */
    @Test
    void conditionalWrite_attributeExists_failsWhenItemAbsent() {
        PutItemRequest request = putRequestWithCondition("pk-cond-4", item("pk-cond-4", "Alice"),
                "attribute_exists(pk)");

        assertThrows(ConditionalCheckFailedException.class, () -> service.putItem(request),
                "attribute_exists should fail when item does not exist");
    }

    /**
     * Req 9.9, 9.10: PutItem throws ValidationException when item size exceeds 400 KB.
     */
    @Test
    void putItem_throwsValidationException_whenItemExceedsMaxSize() {
        // Each char in a String value is 2 bytes in the size estimate.
        // We need > 400 * 1024 = 409600 bytes total.
        // One attribute with a ~210KB string value: (key.length + value.length) * 2 > 409600
        // key = "data" (4 chars), so value must be > (409600/2) - 4 = 204796 chars
        String largeValue = "x".repeat(210_000); // well over the limit
        Map<String, AttributeValue> oversizedItem = new HashMap<>();
        oversizedItem.put("pk", str("pk-big"));
        oversizedItem.put("data", new AttributeValue(AttributeType.STRING, largeValue));

        assertThrows(ValidationException.class,
                () -> service.putItem(putRequest("pk-big", oversizedItem)),
                "Item exceeding 400 KB should throw ValidationException");
    }

    /**
     * Req 9.1, 9.2: Query returns items ordered by SortKey ascending.
     *
     * <p>Items are seeded directly on the leader adapter (index 0) with distinct sort keys,
     * since {@link PutItemRequest} does not expose a sort key field. The query is issued
     * via the service with consistentRead=true so it routes to the leader.
     */
    @Test
    void query_returnsItemsOrderedBySortKey() {
        String pk = "order#1";

        leaderAdapter.putItem(pk, "2023-03-01", Map.of("sk", str("2023-03-01")));
        leaderAdapter.putItem(pk, "2023-01-01", Map.of("sk", str("2023-01-01")));
        leaderAdapter.putItem(pk, "2023-02-01", Map.of("sk", str("2023-02-01")));

        QueryRequest queryRequest = new QueryRequest(
                TABLE_ID, pk,
                "pk = :pk",
                Map.of(":startKey", str("2023-01-01")),
                true, null, null, null);

        QueryResult result = service.query(queryRequest);

        assertEquals(3, result.getCount(), "Query should return all 3 items");
        List<Map<String, AttributeValue>> items = result.getItems();
        assertEquals("2023-01-01", items.get(0).get("sk").getValue(), "First item should have earliest sort key");
        assertEquals("2023-02-01", items.get(1).get("sk").getValue(), "Second item should be in ascending order");
        assertEquals("2023-03-01", items.get(2).get("sk").getValue(), "Third item should have latest sort key");
    }
}
