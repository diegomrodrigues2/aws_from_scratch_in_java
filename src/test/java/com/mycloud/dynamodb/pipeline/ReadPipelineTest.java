package com.mycloud.dynamodb.pipeline;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.api.GetItemRequest;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.consensus.LeaderElectionService;
import com.mycloud.dynamodb.exception.ResourceNotFoundException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaRole;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.repository.InMemoryReplicationGroupRepository;
import com.mycloud.dynamodb.storage.MockStorageNodeAdapter;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link ReadPipeline}.
 *
 * <p>Validates Requirements 5.1, 5.2, 5.3, 5.6, 5.7.
 */
class ReadPipelineTest {

    private static final String GROUP_ID = "rg-1";
    private static final String PARTITION_ID = "p-1";
    private static final String TABLE_ID = "table-1";

    private MockStorageNodeAdapter leaderAdapter;
    private MockStorageNodeAdapter follower1Adapter;
    private MockStorageNodeAdapter follower2Adapter;

    private LeaderElectionService leaderElectionService;
    private ReadPipeline readPipeline;
    private PartitionContext partitionContext;

    @BeforeEach
    void setUp() {
        leaderAdapter = new MockStorageNodeAdapter("node-leader", "az-1");
        follower1Adapter = new MockStorageNodeAdapter("node-follower-1", "az-2");
        follower2Adapter = new MockStorageNodeAdapter("node-follower-2", "az-3");

        List<StorageNodeAdapter> replicas = List.of(leaderAdapter, follower1Adapter, follower2Adapter);

        // Build LeaderElectionService with in-memory dependencies
        InMemoryReplicationGroupRepository groupRepo = new InMemoryReplicationGroupRepository();
        groupRepo.save(buildReplicationGroup());

        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        MetadataService metadataService = new MetadataService(serviceRegistry);

        leaderElectionService = new LeaderElectionService(groupRepo, lockManager, metadataService);

        readPipeline = new ReadPipeline(leaderElectionService);
        partitionContext = new PartitionContext(PARTITION_ID, GROUP_ID, "replica-leader", replicas);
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

    private void electLeader() {
        leaderElectionService.electLeader(GROUP_ID);
    }

    private Map<String, AttributeValue> itemWith(String pk, String name, String email) {
        return Map.of(
                "pk", new AttributeValue(AttributeType.STRING, pk),
                "name", new AttributeValue(AttributeType.STRING, name),
                "email", new AttributeValue(AttributeType.STRING, email)
        );
    }

    private GetItemRequest consistentGet(String pk, String sk) {
        return new GetItemRequest(TABLE_ID, pk, sk, true, null);
    }

    private GetItemRequest eventualGet(String pk, String sk) {
        return new GetItemRequest(TABLE_ID, pk, sk, false, null);
    }

    private GetItemRequest projectedGet(String pk, String sk, String projection) {
        return new GetItemRequest(TABLE_ID, pk, sk, false, projection);
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    /**
     * Req 5.1: ConsistentRead routes to the leader (index 0 in replicas list).
     * Item is placed only in the leader adapter; consistent read must find it.
     */
    @Test
    void getItem_consistentRead_routesToLeader() {
        electLeader();
        leaderAdapter.putItem("user#1", null, itemWith("user#1", "Alice", "alice@example.com"));

        ReadResult result = readPipeline.getItem(consistentGet("user#1", null), partitionContext);

        assertTrue(result.isFound(), "ConsistentRead should find item stored in leader");
        assertEquals("user#1", result.getPartitionKey());
    }

    /**
     * Req 5.2: EventuallyConsistentRead routes to any replica (round-robin).
     * Item is placed in all replicas; eventual read must find it.
     */
    @Test
    void getItem_eventualRead_routesToReplica() {
        Map<String, AttributeValue> item = itemWith("user#2", "Bob", "bob@example.com");
        leaderAdapter.putItem("user#2", null, item);
        follower1Adapter.putItem("user#2", null, item);
        follower2Adapter.putItem("user#2", null, item);

        ReadResult result = readPipeline.getItem(eventualGet("user#2", null), partitionContext);

        assertTrue(result.isFound(), "EventualRead should find item stored in any replica");
        assertEquals("user#2", result.getPartitionKey());
    }

    /**
     * Req 5.3: ConsistentRead must throw ResourceNotFoundException when the leader
     * lease has expired (no election performed).
     */
    @Test
    void getItem_consistentRead_throwsException_whenLeaseExpired() {
        // No electLeader() call — lease is absent/expired
        leaderAdapter.putItem("user#3", null, itemWith("user#3", "Carol", "carol@example.com"));

        assertThrows(ResourceNotFoundException.class,
                () -> readPipeline.getItem(consistentGet("user#3", null), partitionContext),
                "ConsistentRead with expired lease must throw ResourceNotFoundException");
    }

    /**
     * Req 5.7: getItem for a non-existent key returns a not-found ReadResult.
     */
    @Test
    void getItem_returnsNotFound_forMissingItem() {
        electLeader();

        ReadResult result = readPipeline.getItem(consistentGet("nonexistent#key", null), partitionContext);

        assertFalse(result.isFound(), "Missing item should return not-found ReadResult");
        assertNull(result.getItem());
    }

    /**
     * Req 5.6: ProjectionExpression filters the returned attributes to only the
     * requested fields.
     */
    @Test
    void getItem_appliesProjectionExpression() {
        Map<String, AttributeValue> item = itemWith("user#4", "Dave", "dave@example.com");
        leaderAdapter.putItem("user#4", null, item);
        follower1Adapter.putItem("user#4", null, item);
        follower2Adapter.putItem("user#4", null, item);

        ReadResult result = readPipeline.getItem(projectedGet("user#4", null, "name"), partitionContext);

        assertTrue(result.isFound());
        assertEquals(1, result.getItem().size(), "Projection should return only 1 attribute");
        assertTrue(result.getItem().containsKey("name"), "Projected result must contain 'name'");
        assertFalse(result.getItem().containsKey("email"), "Projected result must not contain 'email'");
        assertFalse(result.getItem().containsKey("pk"), "Projected result must not contain 'pk'");
    }

    /**
     * Req 5.6: When no ProjectionExpression is set, all attributes are returned.
     */
    @Test
    void getItem_returnsAllAttributes_whenNoProjection() {
        Map<String, AttributeValue> item = itemWith("user#5", "Eve", "eve@example.com");
        leaderAdapter.putItem("user#5", null, item);
        follower1Adapter.putItem("user#5", null, item);
        follower2Adapter.putItem("user#5", null, item);

        ReadResult result = readPipeline.getItem(eventualGet("user#5", null), partitionContext);

        assertTrue(result.isFound());
        assertEquals(3, result.getItem().size(), "All 3 attributes should be returned without projection");
        assertTrue(result.getItem().containsKey("pk"));
        assertTrue(result.getItem().containsKey("name"));
        assertTrue(result.getItem().containsKey("email"));
    }

    /**
     * Req 5.4: query returns items ordered by sort key ascending.
     */
    @Test
    void query_returnsItemsOrderedBySortKey() {
        electLeader();
        String pk = "order#1";
        leaderAdapter.putItem(pk, "2023-03-01", Map.of("sk", new AttributeValue(AttributeType.STRING, "2023-03-01")));
        leaderAdapter.putItem(pk, "2023-01-01", Map.of("sk", new AttributeValue(AttributeType.STRING, "2023-01-01")));
        leaderAdapter.putItem(pk, "2023-02-01", Map.of("sk", new AttributeValue(AttributeType.STRING, "2023-02-01")));

        QueryRequest request = new QueryRequest(
                TABLE_ID, pk,
                "pk = :pk",
                Map.of(":startKey", new AttributeValue(AttributeType.STRING, "2023-01-01")),
                true, null, null, null);

        QueryResult result = readPipeline.query(request, partitionContext);

        assertEquals(3, result.getCount(), "Query should return all 3 items");
        List<Map<String, AttributeValue>> items = result.getItems();
        assertEquals("2023-01-01", items.get(0).get("sk").getValue(), "First item should have earliest sort key");
        assertEquals("2023-02-01", items.get(1).get("sk").getValue(), "Second item should be in ascending order");
        assertEquals("2023-03-01", items.get(2).get("sk").getValue(), "Third item should have latest sort key");
    }

    /**
     * Req 5.2: query with consistentRead=false succeeds and returns results.
     */
    @Test
    void query_eventualRead_succeeds() {
        String pk = "product#1";
        Map<String, AttributeValue> item1 = Map.of("sk", new AttributeValue(AttributeType.STRING, "sku-a"));
        Map<String, AttributeValue> item2 = Map.of("sk", new AttributeValue(AttributeType.STRING, "sku-b"));

        leaderAdapter.putItem(pk, "sku-a", item1);
        leaderAdapter.putItem(pk, "sku-b", item2);
        follower1Adapter.putItem(pk, "sku-a", item1);
        follower1Adapter.putItem(pk, "sku-b", item2);
        follower2Adapter.putItem(pk, "sku-a", item1);
        follower2Adapter.putItem(pk, "sku-b", item2);

        QueryRequest request = new QueryRequest(
                TABLE_ID, pk,
                "pk = :pk",
                Map.of(":startKey", new AttributeValue(AttributeType.STRING, "sku-a")),
                false, null, null, null);

        QueryResult result = readPipeline.query(request, partitionContext);

        assertTrue(result.getCount() > 0, "EventualRead query should return results");
    }
}
