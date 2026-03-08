package com.mycloud.dynamodb.index;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.consensus.LeaderElectionService;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.ProjectionType;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaRole;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.model.WALEntry;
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
 * Unit tests for {@link IndexManager} — GSI functionality.
 *
 * <p>Validates Requirements 11.1, 11.4, 11.5, 11.7.
 */
class IndexManagerGSITest {

    private static final String TABLE_ID    = "table-products";
    private static final String GROUP_ID    = "rg-gsi-1";
    private static final String PARTITION_ID = "p-gsi-1";

    private static final String GSI_PK_ATTR  = "category";
    private static final String GSI_SK_ATTR  = "price";
    private static final String INDEX_NAME   = "category-price-index";

    private WritePipeline writePipeline;
    private ReadPipeline readPipeline;
    private PartitionContext partitionContext;

    private IndexManager indexManager;

    @BeforeEach
    void setUp() {
        MockStorageNodeAdapter leader    = new MockStorageNodeAdapter("node-leader",     "az-1");
        MockStorageNodeAdapter follower1 = new MockStorageNodeAdapter("node-follower-1", "az-2");
        MockStorageNodeAdapter follower2 = new MockStorageNodeAdapter("node-follower-2", "az-3");

        List<StorageNodeAdapter> replicas = List.of(leader, follower1, follower2);

        InMemoryReplicationGroupRepository groupRepo = new InMemoryReplicationGroupRepository();
        groupRepo.save(buildReplicationGroup());

        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        MetadataService metadataService = new MetadataService(serviceRegistry);

        LeaderElectionService leaderElectionService =
                new LeaderElectionService(groupRepo, lockManager, metadataService);
        leaderElectionService.electLeader(GROUP_ID);

        writePipeline    = new WritePipeline();
        readPipeline     = new ReadPipeline(leaderElectionService);
        partitionContext = new PartitionContext(PARTITION_ID, GROUP_ID, "replica-leader", replicas);

        indexManager = new IndexManager(writePipeline, readPipeline, partitionContext);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private ReplicationGroup buildReplicationGroup() {
        Replica r0 = new Replica("replica-leader",     "node-leader",     "az-1",
                ReplicaRole.LEADER,   ReplicaStatus.HEALTHY, 100L);
        Replica r1 = new Replica("replica-follower-1", "node-follower-1", "az-2",
                ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 90L);
        Replica r2 = new Replica("replica-follower-2", "node-follower-2", "az-3",
                ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 80L);
        return new ReplicationGroup(GROUP_ID, PARTITION_ID,
                List.of(r0, r1, r2), "replica-leader", 1L);
    }

    private GSIDefinition gsiAllProjection(String indexName) {
        return new GSIDefinition(
                indexName,
                new AttributeDefinition(GSI_PK_ATTR, AttributeType.STRING),
                new AttributeDefinition(GSI_SK_ATTR, AttributeType.NUMBER),
                ProjectionType.ALL,
                Collections.emptyList(),
                new ProvisionedThroughput(5, 5));
    }

    private WALEntry putWALEntry(String pk, String sk, Map<String, AttributeValue> item) {
        return new WALEntry(1L, PARTITION_ID, OperationType.PUT_ITEM,
                pk, sk, item, System.currentTimeMillis(), "checksum-test");
    }

    private QueryRequest eventualQuery(String gsiPkValue) {
        return new QueryRequest(TABLE_ID, gsiPkValue,
                "category = :cat", Collections.emptyMap(),
                false, null, INDEX_NAME, null);
    }

    private QueryRequest consistentQuery(String gsiPkValue) {
        return new QueryRequest(TABLE_ID, gsiPkValue,
                "category = :cat", Collections.emptyMap(),
                true, null, INDEX_NAME, null);
    }

    // ── Test 1: createGSI registers definition (Req 11.1) ────────────────────

    /**
     * Req 11.1 — createGlobalSecondaryIndex registers the GSI definition with
     * independent partition configuration.
     */
    @Test
    void createGSI_registersDefinition() {
        GSIDefinition gsi = gsiAllProjection(INDEX_NAME);

        indexManager.createGlobalSecondaryIndex(TABLE_ID, gsi);

        List<GSIDefinition> defs = indexManager.getGsiDefinitions(TABLE_ID);
        assertEquals(1, defs.size());
        assertEquals(gsi, defs.get(0));
    }

    // ── Test 2: GSI limit enforced at 20 (Req 11.7) ──────────────────────────

    /**
     * Req 11.7 — at most 20 GSIs per table; the 21st creation must throw ValidationException.
     */
    @Test
    void createGSI_throwsValidationException_whenLimitExceeded() {
        for (int i = 1; i <= 20; i++) {
            indexManager.createGlobalSecondaryIndex(TABLE_ID,
                    gsiAllProjection("gsi-index-" + i));
        }

        GSIDefinition twentyFirst = gsiAllProjection("gsi-index-21");

        assertThrows(ValidationException.class,
                () -> indexManager.createGlobalSecondaryIndex(TABLE_ID, twentyFirst),
                "Creating a 21st GSI must throw ValidationException");
    }

    // ── Test 3: ConsistentRead rejected on GSI (Req 11.4, 11.5) ─────────────

    /**
     * Req 11.4, 11.5 — querying a GSI with ConsistentRead=true must throw ValidationException.
     */
    @Test
    void queryGSI_rejectsConsistentRead() {
        indexManager.createGlobalSecondaryIndex(TABLE_ID, gsiAllProjection(INDEX_NAME));

        QueryRequest consistentRequest = consistentQuery("electronics");

        assertThrows(ValidationException.class,
                () -> indexManager.queryGSI(TABLE_ID, INDEX_NAME, consistentRequest),
                "ConsistentRead=true on a GSI must throw ValidationException");
    }

    // ── Test 4: Eventual read succeeds after CDC propagation (Req 11.4) ──────

    /**
     * Req 11.4 — querying a GSI with ConsistentRead=false succeeds and returns
     * items propagated via the CDCConsumer (onWriteCommitted).
     */
    @Test
    void queryGSI_succeedsWithEventualRead() {
        indexManager.createGlobalSecondaryIndex(TABLE_ID, gsiAllProjection(INDEX_NAME));

        Map<String, AttributeValue> item = Map.of(
                "productId", new AttributeValue(AttributeType.STRING, "prod-1"),
                GSI_PK_ATTR, new AttributeValue(AttributeType.STRING, "electronics"),
                GSI_SK_ATTR, new AttributeValue(AttributeType.NUMBER, 299.99)
        );

        WALEntry entry = putWALEntry("prod-1", null, item);
        indexManager.onWriteCommitted(entry, partitionContext);

        QueryResult result = indexManager.queryGSI(TABLE_ID, INDEX_NAME, eventualQuery("electronics"));

        assertEquals(1, result.getCount(), "GSI must return the item propagated via CDC");
        Map<String, AttributeValue> stored = result.getItems().get(0);
        assertEquals("electronics", stored.get(GSI_PK_ATTR).getValue(),
                "Stored item must have the correct GSI partition key value");
    }
}
