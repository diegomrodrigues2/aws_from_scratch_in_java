package com.mycloud.dynamodb.consensus;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.exception.ResourceNotFoundException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaRole;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.repository.InMemoryReplicationGroupRepository;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for LeaderElectionService.
 * Requirements: 7.1, 7.3, 7.4, 7.6, 7.8, 7.9
 */
class LeaderElectionServiceTest {

    private InMemoryReplicationGroupRepository groupRepository;
    private LockManager lockManager;
    private MetadataService metadataService;
    private LeaderElectionService service;

    @BeforeEach
    void setUp() {
        groupRepository = new InMemoryReplicationGroupRepository();
        lockManager = new LockManager(new InMemoryLockRepository());
        ServiceRegistry registry = new ServiceRegistry(new InMemoryServiceInstanceRepository(), 30_000L);
        metadataService = new MetadataService(registry);
        service = new LeaderElectionService(groupRepository, lockManager, metadataService);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Replica healthyReplica(String id, long lsn) {
        return new Replica(id, "node-" + id, "az-1", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, lsn);
    }

    private Replica unhealthyReplica(String id) {
        return new Replica(id, "node-" + id, "az-1", ReplicaRole.FOLLOWER, ReplicaStatus.UNHEALTHY, 0L);
    }

    private ReplicationGroup group(String groupId, List<Replica> replicas) {
        return new ReplicationGroup(groupId, "partition-" + groupId, replicas, null, 1L);
    }

    // ── LSN prioritization (Req 7.6) ─────────────────────────────────────────

    @Test
    void electLeader_selectsReplicaWithHighestLSN() {
        Replica r1 = healthyReplica("replica-1", 100L);
        Replica r2 = healthyReplica("replica-2", 200L);
        Replica r3 = healthyReplica("replica-3", 300L);
        groupRepository.save(group("group-1", List.of(r1, r2, r3)));

        ElectionResult result = service.electLeader("group-1");

        assertEquals("replica-3", result.getElectedLeaderId());
    }

    // ── Success result (Req 7.1) ──────────────────────────────────────────────

    @Test
    void electLeader_returnsSuccess_whenHealthyReplicasExist() {
        groupRepository.save(group("group-2", List.of(
                healthyReplica("r-a", 50L),
                healthyReplica("r-b", 75L))));

        ElectionResult result = service.electLeader("group-2");

        assertTrue(result.isSuccess());
    }

    // ── Unknown group (Req 7.3) ───────────────────────────────────────────────

    @Test
    void electLeader_throwsResourceNotFoundException_forUnknownGroup() {
        assertThrows(ResourceNotFoundException.class,
                () -> service.electLeader("nonexistent-group"));
    }

    // ── No healthy replicas → failure (Req 7.9) ───────────────────────────────

    @Test
    void electLeader_returnsFailure_whenNoHealthyReplicas() {
        groupRepository.save(group("group-3", List.of(
                unhealthyReplica("r-x"),
                unhealthyReplica("r-y"))));

        ElectionResult result = service.electLeader("group-3");

        assertFalse(result.isSuccess());
    }

    // ── Observer notification on success (Req 7.8) ───────────────────────────

    @Test
    void electLeader_notifiesObservers_onSuccess() {
        groupRepository.save(group("group-4", List.of(healthyReplica("r-1", 10L))));

        List<LeaderChangeEvent> events = new ArrayList<>();
        service.registerObserver(events::add);

        service.electLeader("group-4");

        assertEquals(1, events.size());
        assertEquals("group-4", events.get(0).getReplicationGroupId());
    }

    // ── Observer notified with partitionUnavailable=true (Req 7.9) ───────────

    @Test
    void electLeader_notifiesObservers_withPartitionUnavailable_whenNoHealthyReplicas() {
        groupRepository.save(group("group-5", List.of(unhealthyReplica("r-dead"))));

        List<LeaderChangeEvent> events = new ArrayList<>();
        service.registerObserver(events::add);

        service.electLeader("group-5");

        assertEquals(1, events.size());
        assertTrue(events.get(0).isPartitionUnavailable());
    }

    // ── Lease renewal (Req 7.4) ───────────────────────────────────────────────

    @Test
    void renewLease_returnsTrue_forCurrentLeader() {
        groupRepository.save(group("group-6", List.of(healthyReplica("r-leader", 100L))));
        service.electLeader("group-6");

        boolean renewed = service.renewLease("group-6", "r-leader");

        assertTrue(renewed);
    }

    @Test
    void renewLease_returnsFalse_forNonLeader() {
        groupRepository.save(group("group-7", List.of(
                healthyReplica("r-leader", 200L),
                healthyReplica("r-other", 100L))));
        service.electLeader("group-7");

        boolean renewed = service.renewLease("group-7", "r-other");

        assertFalse(renewed);
    }

    // ── Lease validity (Req 7.4) ──────────────────────────────────────────────

    @Test
    void isLeaseValid_returnsTrue_afterElection() {
        groupRepository.save(group("group-8", List.of(healthyReplica("r-1", 50L))));
        service.electLeader("group-8");

        assertTrue(service.isLeaseValid("group-8"));
    }

    // ── getCurrentLeader (Req 7.1) ────────────────────────────────────────────

    @Test
    void getCurrentLeader_returnsElectedLeader() {
        groupRepository.save(group("group-9", List.of(
                healthyReplica("r-low", 10L),
                healthyReplica("r-high", 999L))));
        service.electLeader("group-9");

        Optional<String> leader = service.getCurrentLeader("group-9");

        assertTrue(leader.isPresent());
        assertEquals("r-high", leader.get());
    }
}
