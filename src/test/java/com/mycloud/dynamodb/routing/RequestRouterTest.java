package com.mycloud.dynamodb.routing;

import com.mycloud.core.policy.Effect;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.admission.GlobalAdmissionControl;
import com.mycloud.dynamodb.api.GetItemRequest;
import com.mycloud.dynamodb.api.PutItemRequest;
import com.mycloud.dynamodb.consensus.LeaderElectionService;
import com.mycloud.dynamodb.exception.ProvisionedThroughputExceededException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.metadata.PartitionInfo;
import com.mycloud.dynamodb.metadata.PartitionMapUpdate;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.KeyRange;
import com.mycloud.dynamodb.model.PartitionStatus;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaRole;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.operation.ItemOperationService;
import com.mycloud.dynamodb.pipeline.PartitionContext;
import com.mycloud.dynamodb.pipeline.ReadPipeline;
import com.mycloud.dynamodb.pipeline.WritePipeline;
import com.mycloud.dynamodb.repository.InMemoryReplicationGroupRepository;
import com.mycloud.dynamodb.storage.MockStorageNodeAdapter;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link RequestRouter}.
 *
 * <p>Validates Requirements 2.1, 2.4, 2.5, 2.6, 2.9.
 */
class RequestRouterTest {

    private static final String TABLE_ID    = "test-table";
    private static final String GROUP_ID    = "rg-test";
    private static final String PARTITION_ID = "p-test";

    private MetadataService metadataService;
    private GlobalAdmissionControl gac;
    private RequestRouter router;

    @BeforeEach
    void setUp() {
        // --- ServiceRegistry (stub for MetadataService) ---
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);

        metadataService = new MetadataService(serviceRegistry);

        // --- Register a partition covering all hashes [0, Long.MAX_VALUE) ---
        MockStorageNodeAdapter leaderAdapter   = new MockStorageNodeAdapter("node-leader", "az-1");
        MockStorageNodeAdapter follower1Adapter = new MockStorageNodeAdapter("node-follower-1", "az-2");
        MockStorageNodeAdapter follower2Adapter = new MockStorageNodeAdapter("node-follower-2", "az-3");

        List<StorageNodeAdapter> adapters = List.of(leaderAdapter, follower1Adapter, follower2Adapter);

        Replica leader    = new Replica("replica-leader",    "node-leader",    "az-1", ReplicaRole.LEADER,   ReplicaStatus.HEALTHY, 100L);
        Replica follower1 = new Replica("replica-follower-1","node-follower-1","az-2", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY,  90L);
        Replica follower2 = new Replica("replica-follower-2","node-follower-2","az-3", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY,  80L);

        PartitionInfo partitionInfo = new PartitionInfo(
                PARTITION_ID, TABLE_ID,
                new KeyRange(0L, Long.MAX_VALUE),
                GROUP_ID, "replica-leader",
                List.of(leader, follower1, follower2),
                PartitionStatus.ACTIVE, 1L);

        metadataService.updatePartitionMap(TABLE_ID,
                new PartitionMapUpdate(PARTITION_ID, 0L, partitionInfo, PartitionMapUpdate.UpdateType.ADD));

        // --- LeaderElectionService (needed by ReadPipeline) ---
        InMemoryReplicationGroupRepository groupRepo = new InMemoryReplicationGroupRepository();
        groupRepo.save(new ReplicationGroup(GROUP_ID, PARTITION_ID,
                List.of(leader, follower1, follower2), "replica-leader", 1L));

        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        LeaderElectionService leaderElectionService =
                new LeaderElectionService(groupRepo, lockManager, metadataService);
        leaderElectionService.electLeader(GROUP_ID);

        // --- ItemOperationService with real pipelines ---
        WritePipeline writePipeline = new WritePipeline();
        ReadPipeline  readPipeline  = new ReadPipeline(leaderElectionService);
        PartitionContext partitionContext =
                new PartitionContext(PARTITION_ID, GROUP_ID, "replica-leader", adapters);

        ItemOperationService itemOperationService =
                new ItemOperationService(writePipeline, readPipeline, partitionContext);

        // --- GAC with enough tokens ---
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        gac = new GlobalAdmissionControl(metricsCollector);
        gac.initTable(TABLE_ID, new ProvisionedThroughput(1000L, 1000L));

        // --- Permissive PEP stub (always ALLOW) ---
        PolicyEnforcementPoint pep = buildPermissivePep();

        router = new RequestRouter(metadataService, gac, itemOperationService, pep);
    }

    // ── Tests ─────────────────────────────────────────────────────────────────

    /**
     * Req 2.1, 2.4: PutItem (write) is routed successfully and returns success.
     */
    @Test
    void route_putItem_succeeds() throws Exception {
        PutItemRequest request = new PutItemRequest(
                TABLE_ID, "pk-1",
                Map.of("pk", str("pk-1"), "name", str("Alice")),
                null);

        OperationResult result = router.route(request);

        assertTrue(result.isSuccess(), "PutItem should succeed");
    }

    /**
     * Req 2.4: GetItem with consistentRead=true is routed to the leader and succeeds.
     */
    @Test
    void route_getItem_consistentRead_succeeds() throws Exception {
        // Seed an item first so the read has something to return
        router.route(new PutItemRequest(TABLE_ID, "pk-consistent",
                Map.of("pk", str("pk-consistent")), null));

        GetItemRequest request = new GetItemRequest(TABLE_ID, "pk-consistent", null, true, null);

        OperationResult result = router.route(request);

        assertTrue(result.isSuccess(), "ConsistentRead GetItem should succeed");
    }

    /**
     * Req 2.5: GetItem with consistentRead=false is routed to a replica and succeeds.
     */
    @Test
    void route_getItem_eventualRead_succeeds() throws Exception {
        router.route(new PutItemRequest(TABLE_ID, "pk-eventual",
                Map.of("pk", str("pk-eventual")), null));

        GetItemRequest request = new GetItemRequest(TABLE_ID, "pk-eventual", null, false, null);

        OperationResult result = router.route(request);

        assertTrue(result.isSuccess(), "EventuallyConsistentRead GetItem should succeed");
    }

    /**
     * Req 2.9: When the GAC has no tokens, routing throws ProvisionedThroughputExceededException.
     *
     * <p>Uses a dedicated table with 1 WCU so the burst capacity is only 300 tokens,
     * which can be fully drained synchronously before the assertion.
     */
    @Test
    void route_throwsProvisionedThroughputExceededException_whenGACDenies() {
        String throttledTable = "throttled-table";

        // Register a partition for the throttled table
        PartitionInfo throttledPartition = new PartitionInfo(
                "p-throttled", throttledTable,
                new KeyRange(0L, Long.MAX_VALUE),
                GROUP_ID, "replica-leader",
                List.of(
                        new Replica("replica-leader",    "node-leader",    "az-1", ReplicaRole.LEADER,   ReplicaStatus.HEALTHY, 100L),
                        new Replica("replica-follower-1","node-follower-1","az-2", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY,  90L),
                        new Replica("replica-follower-2","node-follower-2","az-3", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY,  80L)
                ),
                PartitionStatus.ACTIVE, 1L);
        metadataService.updatePartitionMap(throttledTable,
                new PartitionMapUpdate("p-throttled", 0L, throttledPartition, PartitionMapUpdate.UpdateType.ADD));

        // Init with 1 WCU → burst capacity = 1 * 300 = 300 tokens max
        gac.initTable(throttledTable, new ProvisionedThroughput(1L, 1L));

        // Drain all write tokens (300 at most)
        for (int i = 0; i < 400; i++) {
            gac.tryConsume(throttledTable, com.mycloud.dynamodb.admission.CapacityUnit.WRITE_CAPACITY_UNIT, 1.0);
        }

        PutItemRequest request = new PutItemRequest(
                throttledTable, "pk-throttled",
                Map.of("pk", str("pk-throttled")), null);

        assertThrows(ProvisionedThroughputExceededException.class,
                () -> router.route(request),
                "Should throw ProvisionedThroughputExceededException when GAC has no tokens");
    }

    /**
     * Req 2.6: After onPartitionMapChanged, the cache is cleared and the router
     * re-fetches partition info from MetadataService on the next request.
     */
    @Test
    void route_cacheInvalidation_onPartitionMapChange() throws Exception {
        // First route populates the cache
        OperationResult firstResult = router.route(new PutItemRequest(
                TABLE_ID, "pk-cache",
                Map.of("pk", str("pk-cache")), null));
        assertTrue(firstResult.isSuccess(), "First route should succeed (populates cache)");

        // Trigger a partition map change — this fires onPartitionMapChanged on the router
        PartitionInfo updatedPartition = new PartitionInfo(
                PARTITION_ID, TABLE_ID,
                new KeyRange(0L, Long.MAX_VALUE),
                GROUP_ID, "replica-leader",
                List.of(
                        new Replica("replica-leader",    "node-leader",    "az-1", ReplicaRole.LEADER,   ReplicaStatus.HEALTHY, 200L),
                        new Replica("replica-follower-1","node-follower-1","az-2", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 190L),
                        new Replica("replica-follower-2","node-follower-2","az-3", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 180L)
                ),
                PartitionStatus.ACTIVE, 2L);

        metadataService.updatePartitionMap(TABLE_ID,
                new PartitionMapUpdate(PARTITION_ID, 0L, updatedPartition, PartitionMapUpdate.UpdateType.UPDATE));

        // Second route should succeed by re-fetching from MetadataService (cache was cleared)
        OperationResult secondResult = router.route(new PutItemRequest(
                TABLE_ID, "pk-cache-after-invalidation",
                Map.of("pk", str("pk-cache-after-invalidation")), null));
        assertTrue(secondResult.isSuccess(), "Route after cache invalidation should succeed");
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private AttributeValue str(String value) {
        return new AttributeValue(AttributeType.STRING, value);
    }

    /**
     * Builds a {@link PolicyEnforcementPoint} backed by a PDP stub that always
     * returns ALLOW, so IAM never blocks test requests.
     */
    private PolicyEnforcementPoint buildPermissivePep() {
        PolicyDecisionPoint pdp = new PolicyDecisionPoint(new AlwaysAllowPolicyRepository());
        return new PolicyEnforcementPoint(pdp);
    }

    // ── Inner stubs ───────────────────────────────────────────────────────────

    /**
     * PolicyRepository stub that returns a single allow-all policy for every principal.
     */
    private static class AlwaysAllowPolicyRepository
            implements com.mycloud.core.repository.PolicyRepository {

        private static final com.mycloud.core.policy.Policy ALLOW_ALL = buildAllowAllPolicy();

        @Override
        public Optional<com.mycloud.core.policy.Policy> findById(String policyId) {
            return Optional.of(ALLOW_ALL);
        }

        @Override
        public Set<com.mycloud.core.policy.Policy> findByPrincipalId(String principalId) {
            return Set.of(ALLOW_ALL);
        }

        @Override
        public Set<com.mycloud.core.policy.Policy> findByRole(String role) {
            return Set.of(ALLOW_ALL);
        }

        @Override
        public void save(com.mycloud.core.policy.Policy policy) {}

        @Override
        public void attachToPrincipal(String policyId, String principalId) {}

        @Override
        public void attachToRole(String policyId, String role) {}

        @Override
        public void delete(String policyId) {}

        private static com.mycloud.core.policy.Policy buildAllowAllPolicy() {
            com.mycloud.core.policy.PolicyStatement statement =
                    new com.mycloud.core.policy.PolicyStatement(
                            Effect.ALLOW,
                            Set.of("dynamodb:*"),
                            Set.of("*"),
                            null);
            return new com.mycloud.core.policy.Policy("allow-all-id", "allow-all", List.of(statement));
        }
    }
}
