package com.mycloud.dynamodb.admin;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.metadata.PartitionInfo;
import com.mycloud.dynamodb.metadata.PartitionMapUpdate;
import com.mycloud.dynamodb.model.KeyRange;
import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.Partition;
import com.mycloud.dynamodb.model.PartitionStatus;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaRole;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import com.mycloud.dynamodb.repository.InMemoryPartitionRepository;
import com.mycloud.dynamodb.repository.InMemoryReplicationGroupRepository;
import com.mycloud.dynamodb.storage.StorageNodeInfo;
import com.mycloud.dynamodb.storage.StorageNodeManagerFacade;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for AutoAdmin.
 * Requirements: 13.1, 13.2, 13.6, 13.9, 14.1, 14.7
 */
class AutoAdminTest {

    private InMemoryPartitionRepository partitionRepo;
    private InMemoryReplicationGroupRepository groupRepo;
    private MetadataService metadataService;
    private MetricsCollector metricsCollector;

    /** Stub facade: no compute infrastructure required. */
    private static final StorageNodeManagerFacade STUB_MANAGER = new StorageNodeManagerFacade() {
        @Override
        public Map<String, StorageNodeInfo> getNodes() {
            return Collections.emptyMap();
        }

        @Override
        public StorageNodeStatus healthCheck(String nodeId) {
            return new StorageNodeStatus(nodeId, "az-1", NodeHealth.HEALTHY, 0, 0, 0, 0);
        }

        @Override
        public StorageNodeInfo replaceUnhealthyNode(String nodeId) {
            String newId = "sn-replacement-" + nodeId;
            return new StorageNodeInfo(newId, "az-1", newId + ".internal", 9090, NodeHealth.STARTING);
        }
    };

    @BeforeEach
    void setUp() {
        partitionRepo = new InMemoryPartitionRepository();
        groupRepo = new InMemoryReplicationGroupRepository();
        ServiceRegistry registry = new ServiceRegistry(new InMemoryServiceInstanceRepository(), 30_000L);
        metadataService = new MetadataService(registry);
        metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private AutoAdmin autoAdmin(long cooldownMs) {
        return new AutoAdmin(partitionRepo, groupRepo, metadataService,
                STUB_MANAGER, metricsCollector, cooldownMs);
    }

    private AutoAdmin autoAdmin() {
        return autoAdmin(AutoAdmin.DEFAULT_COOLDOWN_MS);
    }

    /**
     * Creates a partition + replication group and registers the partition in MetadataService.
     */
    private Partition createPartition(String partitionId, String tableId,
                                      long start, long end,
                                      long sizeBytes, long consumedRCU, long consumedWCU) {
        String groupId = "rg-" + partitionId;
        KeyRange range = new KeyRange(start, end);

        Replica replica = new Replica("r-1", "sn-1", "az-1",
                ReplicaRole.LEADER, ReplicaStatus.HEALTHY, 0L);
        ReplicationGroup group = new ReplicationGroup(groupId, partitionId,
                List.of(replica), "r-1", 1L);

        Partition partition = new Partition(partitionId, tableId, range,
                groupId, PartitionStatus.ACTIVE, sizeBytes, consumedRCU, consumedWCU);

        partitionRepo.save(partition);
        groupRepo.save(group);

        PartitionInfo info = new PartitionInfo(partitionId, tableId, range,
                groupId, "r-1", List.of(replica), PartitionStatus.ACTIVE, 1L);
        metadataService.updatePartitionMap(tableId,
                new PartitionMapUpdate(partitionId, start, info, PartitionMapUpdate.UpdateType.ADD));

        return partition;
    }

    // ── Split by size ─────────────────────────────────────────────────────────

    /**
     * Requirements: 13.1
     * A partition exceeding 10 GB must be split successfully by SizeBasedSplitStrategy.
     */
    @Test
    void splitPartition_bySize_succeeds() {
        long elevenGb = 11L * 1024 * 1024 * 1024;
        createPartition("p-size", "table1", 0L, 1_000_000L, elevenGb, 0L, 0L);

        SplitResult result = autoAdmin().splitPartition("p-size", new SizeBasedSplitStrategy());

        assertTrue(result.isSuccess(), "Split should succeed for oversized partition");
        assertNotNull(result.getChildPartitionId1());
        assertNotNull(result.getChildPartitionId2());
        assertTrue(partitionRepo.findById("p-size").isEmpty(), "Parent partition should be deleted");
        assertTrue(partitionRepo.findById(result.getChildPartitionId1()).isPresent());
        assertTrue(partitionRepo.findById(result.getChildPartitionId2()).isPresent());
    }

    // ── Split by throughput ───────────────────────────────────────────────────

    /**
     * Requirements: 13.2
     * A partition exceeding 3000 RCU/s must be split by ThroughputBasedSplitStrategy.
     */
    @Test
    void splitPartition_byThroughput_succeeds() {
        createPartition("p-tput", "table2", 0L, 1_000_000L, 0L, 3500L, 0L);

        SplitResult result = autoAdmin().splitPartition("p-tput", new ThroughputBasedSplitStrategy());

        assertTrue(result.isSuccess(), "Split should succeed for high-throughput partition");
        assertNotNull(result.getChildPartitionId1());
        assertNotNull(result.getChildPartitionId2());
        assertTrue(result.getSplitPoint() > 0L);
    }

    // ── Cooldown ──────────────────────────────────────────────────────────────

    /**
     * Requirements: 13.6
     * Immediately after a successful split, isCooldownElapsed must return false
     * when a very long cooldown is configured.
     */
    @Test
    void splitPartition_respectsCooldown() {
        long elevenGb = 11L * 1024 * 1024 * 1024;
        createPartition("p-cool", "table3", 0L, 1_000_000L, elevenGb, 0L, 0L);

        AutoAdmin admin = autoAdmin(Long.MAX_VALUE / 2);

        SplitResult first = admin.splitPartition("p-cool", new SizeBasedSplitStrategy());
        assertTrue(first.isSuccess(), "First split should succeed");

        assertFalse(admin.isCooldownElapsed("p-cool"),
                "Cooldown should not have elapsed immediately after split");
    }

    // ── Rollback on failure ───────────────────────────────────────────────────

    /**
     * Requirements: 13.9
     * When the key range is degenerate (start == end), the split point equals start
     * and fails validation. The partition must be reverted to ACTIVE.
     */
    @Test
    void splitPartition_rollsBack_onFailure() {
        // KeyRange [5,5]: uniform median == 5 == startHash → split point not strictly inside range
        createPartition("p-fail", "table4", 5L, 5L, 0L, 0L, 0L);

        SplitResult result = autoAdmin().splitPartition("p-fail", new SizeBasedSplitStrategy());

        assertFalse(result.isSuccess(), "Split should fail for degenerate key range");
        assertNotNull(result.getErrorMessage());

        Partition reverted = partitionRepo.findById("p-fail").orElseThrow();
        assertEquals(PartitionStatus.ACTIVE, reverted.getStatus(),
                "Partition must be reverted to ACTIVE after failed split");
    }

    // ── addLogReplica ─────────────────────────────────────────────────────────

    /**
     * Requirements: 14.1, 14.7
     * addLogReplica must add exactly one LOG_REPLICA to the group.
     */
    @Test
    void addLogReplica_addsReplicaToGroup() {
        String groupId = "rg-log-test";
        Replica r1 = new Replica("r-1", "sn-1", "az-1", ReplicaRole.LEADER, ReplicaStatus.HEALTHY, 0L);
        Replica r2 = new Replica("r-2", "sn-2", "az-2", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 0L);
        groupRepo.save(new ReplicationGroup(groupId, "p-log", List.of(r1, r2), "r-1", 1L));

        autoAdmin().addLogReplica(groupId);

        ReplicationGroup updated = groupRepo.findById(groupId).orElseThrow();
        assertEquals(3, updated.getReplicas().size());
        long logCount = updated.getReplicas().stream()
                .filter(r -> r.getRole() == ReplicaRole.LOG_REPLICA).count();
        assertEquals(1, logCount, "Exactly one LOG_REPLICA should be present");
    }

    /**
     * Requirements: 14.1, 14.7
     * Calling addLogReplica twice must be idempotent — only one log replica added.
     */
    @Test
    void addLogReplica_isIdempotent() {
        String groupId = "rg-idem-test";
        Replica r1 = new Replica("r-1", "sn-1", "az-1", ReplicaRole.LEADER, ReplicaStatus.HEALTHY, 0L);
        groupRepo.save(new ReplicationGroup(groupId, "p-idem", List.of(r1), "r-1", 1L));

        AutoAdmin admin = autoAdmin();
        admin.addLogReplica(groupId);
        admin.addLogReplica(groupId); // second call must be a no-op

        ReplicationGroup updated = groupRepo.findById(groupId).orElseThrow();
        long logCount = updated.getReplicas().stream()
                .filter(r -> r.getRole() == ReplicaRole.LOG_REPLICA).count();
        assertEquals(1, logCount, "addLogReplica must be idempotent");
    }

    // ── removeLogReplica ──────────────────────────────────────────────────────

    /**
     * Requirements: 14.7
     * removeLogReplica must restore the group to its original replica count.
     */
    @Test
    void removeLogReplica_removesReplicaFromGroup() {
        String groupId = "rg-remove-test";
        Replica r1 = new Replica("r-1", "sn-1", "az-1", ReplicaRole.LEADER, ReplicaStatus.HEALTHY, 0L);
        Replica r2 = new Replica("r-2", "sn-2", "az-2", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 0L);
        groupRepo.save(new ReplicationGroup(groupId, "p-remove", List.of(r1, r2), "r-1", 1L));

        AutoAdmin admin = autoAdmin();
        admin.addLogReplica(groupId);
        assertEquals(3, groupRepo.findById(groupId).orElseThrow().getReplicas().size());

        admin.removeLogReplica(groupId);

        ReplicationGroup afterRemove = groupRepo.findById(groupId).orElseThrow();
        assertEquals(2, afterRemove.getReplicas().size(), "Group must return to original replica count");
        long logCount = afterRemove.getReplicas().stream()
                .filter(r -> r.getRole() == ReplicaRole.LOG_REPLICA).count();
        assertEquals(0, logCount, "No LOG_REPLICA should remain after removal");
    }

    // ── healReplicationGroup ──────────────────────────────────────────────────

    /**
     * Requirements: 13.9 (healing path)
     * healReplicationGroup must replace UNHEALTHY replicas and increment the map version.
     */
    @Test
    void healReplicationGroup_updatesGroup_whenReplicaUnhealthy() {
        String groupId = "rg-heal-test";
        String partitionId = "p-heal";
        String tableId = "table-heal";

        Replica healthy = new Replica("r-1", "sn-1", "az-1",
                ReplicaRole.LEADER, ReplicaStatus.HEALTHY, 0L);
        Replica unhealthy = new Replica("r-2", "sn-bad", "az-2",
                ReplicaRole.FOLLOWER, ReplicaStatus.UNHEALTHY, 0L);
        groupRepo.save(new ReplicationGroup(groupId, partitionId,
                List.of(healthy, unhealthy), "r-1", 1L));

        // Register partition so updateMetadataServiceForGroup can resolve it
        Partition partition = new Partition(partitionId, tableId,
                new KeyRange(0L, 1_000_000L), groupId, PartitionStatus.ACTIVE, 0L, 0L, 0L);
        partitionRepo.save(partition);

        autoAdmin().healReplicationGroup(groupId);

        ReplicationGroup healed = groupRepo.findById(groupId).orElseThrow();
        assertEquals(2L, healed.getMapVersion(), "Map version must be incremented after healing");
        long unhealthyCount = healed.getReplicas().stream()
                .filter(r -> r.getStatus() == ReplicaStatus.UNHEALTHY).count();
        assertEquals(0, unhealthyCount, "No UNHEALTHY replicas should remain after successful healing");
    }
}
