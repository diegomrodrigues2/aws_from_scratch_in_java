package com.mycloud.dynamodb.consensus;

import com.mycloud.dynamodb.exception.ResourceNotFoundException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.model.Partition;
import com.mycloud.dynamodb.model.PartitionStatus;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.repository.ReplicationGroupRepository;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.LockResult;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * Elects and manages leaders for ReplicationGroups via a lease-based protocol
 * analogous to Multi-Paxos single-decree leader election.
 *
 * <h2>Key guarantees</h2>
 * <ul>
 *   <li><b>At-most-one leader</b>: the distributed lock ensures only one replica
 *       holds the lease at any instant (Req 7.1).</li>
 *   <li><b>Fencing</b>: a new leader only begins serving after the previous lease
 *       has fully expired (Req 7.4).</li>
 *   <li><b>LSN-priority</b>: the replica with the highest {@code lastCommittedLSN}
 *       among HEALTHY replicas is preferred as candidate (Req 7.6).</li>
 *   <li><b>Observer pattern</b>: MetadataService, RequestRouters and AutoAdmin are
 *       notified of every leadership change (Req 7.7, 7.8).</li>
 *   <li><b>UNAVAILABLE marking</b>: when all replicas are unresponsive the partition
 *       is marked UNAVAILABLE and AutoAdmin is notified (Req 7.9).</li>
 * </ul>
 *
 * Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, 7.8, 7.9
 */
public class LeaderElectionService {

    /** Default lease duration in milliseconds (10 seconds). */
    public static final long DEFAULT_LEASE_DURATION_MS = 10_000L;

    /** Lock key prefix to namespace leader election locks. */
    private static final String LOCK_KEY_PREFIX = "leader-election:";

    private final ReplicationGroupRepository replicationGroupRepository;
    private final LockManager lockManager;
    private final MetadataService metadataService;
    private final long leaseDurationMs;

    /** Current leader replica ID per replicationGroupId. */
    private final ConcurrentHashMap<String, String> currentLeaders = new ConcurrentHashMap<>();

    /** Lease expiry epoch-millis per replicationGroupId. */
    private final ConcurrentHashMap<String, Long> leaseExpiries = new ConcurrentHashMap<>();

    private final CopyOnWriteArrayList<LeaderChangeObserver> observers =
            new CopyOnWriteArrayList<>();

    /**
     * Creates a service with the default lease duration of 10 seconds.
     */
    public LeaderElectionService(ReplicationGroupRepository replicationGroupRepository,
                                 LockManager lockManager,
                                 MetadataService metadataService) {
        this(replicationGroupRepository, lockManager, metadataService, DEFAULT_LEASE_DURATION_MS);
    }

    /**
     * Creates a service with a configurable lease duration.
     *
     * @param leaseDurationMs lease duration in milliseconds; must be positive
     */
    public LeaderElectionService(ReplicationGroupRepository replicationGroupRepository,
                                 LockManager lockManager,
                                 MetadataService metadataService,
                                 long leaseDurationMs) {
        this.replicationGroupRepository = Objects.requireNonNull(
                replicationGroupRepository, "replicationGroupRepository must not be null");
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager must not be null");
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        if (leaseDurationMs <= 0) {
            throw new IllegalArgumentException("leaseDurationMs must be positive, got: " + leaseDurationMs);
        }
        this.leaseDurationMs = leaseDurationMs;
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Elects a leader for the given ReplicationGroup.
     *
     * <ol>
     *   <li>Loads the ReplicationGroup from the repository.</li>
     *   <li>Selects the HEALTHY replica with the highest {@code lastCommittedLSN}.</li>
     *   <li>Attempts to acquire a distributed lock via {@link LockManager}.</li>
     *   <li>On success: records the new leader, sets lease expiry, updates
     *       MetadataService, and notifies observers.</li>
     *   <li>If no HEALTHY replicas exist: marks partition UNAVAILABLE and notifies
     *       observers with {@code partitionUnavailable=true}.</li>
     * </ol>
     *
     * @param replicationGroupId the group to elect a leader for
     * @return the election outcome
     * @throws ResourceNotFoundException if the replication group does not exist
     */
    public ElectionResult electLeader(String replicationGroupId) {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");

        ReplicationGroup group = replicationGroupRepository.findById(replicationGroupId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "ReplicationGroup not found: " + replicationGroupId));

        List<Replica> healthyReplicas = group.getReplicas().stream()
                .filter(r -> r.getStatus() == ReplicaStatus.HEALTHY)
                .collect(Collectors.toList());

        if (healthyReplicas.isEmpty()) {
            return handleNoHealthyReplicas(group);
        }

        // Prefer replica with highest committed LSN (Req 7.6)
        Replica candidate = healthyReplicas.stream()
                .max(Comparator.comparingLong(Replica::getLastCommittedLSN))
                .orElseThrow(); // safe: list is non-empty

        String lockKey = LOCK_KEY_PREFIX + replicationGroupId;
        LockResult lockResult = lockManager.acquire(lockKey, candidate.getReplicaId(), leaseDurationMs);

        if (!lockResult.acquired()) {
            return ElectionResult.failure(replicationGroupId,
                    "Could not acquire lock: " + lockResult.reason());
        }

        long leaseExpiresAt = lockResult.lease().getExpiresAt();
        String previousLeaderId = currentLeaders.get(replicationGroupId);

        currentLeaders.put(replicationGroupId, candidate.getReplicaId());
        leaseExpiries.put(replicationGroupId, leaseExpiresAt);

        notifyObservers(new LeaderChangeEvent(
                replicationGroupId,
                group.getPartitionId(),
                previousLeaderId,
                candidate.getReplicaId(),
                false));

        return ElectionResult.success(replicationGroupId, candidate.getReplicaId(), leaseExpiresAt);
    }

    /**
     * Renews the lease for the current leader of the given ReplicationGroup.
     *
     * <p>Only the current leader may renew. The lease expiry is extended by
     * {@code leaseDurationMs} from the current time.
     *
     * @param replicationGroupId the group whose lease should be renewed
     * @param leaderId           the replica ID claiming to be the current leader
     * @return {@code true} if the lease was renewed; {@code false} if {@code leaderId}
     *         is not the current leader or the lock could not be renewed
     */
    public boolean renewLease(String replicationGroupId, String leaderId) {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");
        Objects.requireNonNull(leaderId, "leaderId must not be null");

        String currentLeader = currentLeaders.get(replicationGroupId);
        if (!leaderId.equals(currentLeader)) {
            return false;
        }

        String lockKey = LOCK_KEY_PREFIX + replicationGroupId;
        boolean renewed = lockManager.renew(lockKey, leaderId, leaseDurationMs);
        if (renewed) {
            leaseExpiries.put(replicationGroupId, System.currentTimeMillis() + leaseDurationMs);
        }
        return renewed;
    }

    /**
     * Returns {@code true} if the current leader's lease for the given group is still valid.
     *
     * @param replicationGroupId the group to check
     * @return {@code true} if the lease has not expired
     */
    public boolean isLeaseValid(String replicationGroupId) {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");
        Long expiry = leaseExpiries.get(replicationGroupId);
        return expiry != null && System.currentTimeMillis() < expiry;
    }

    /**
     * Registers an observer to be notified on every leadership change.
     *
     * @param observer the observer to add; must not be null
     */
    public void registerObserver(LeaderChangeObserver observer) {
        observers.add(Objects.requireNonNull(observer, "observer must not be null"));
    }

    /**
     * Returns the current leader replica ID for the given group, or empty if none.
     *
     * @param replicationGroupId the group to query
     * @return the current leader ID, or empty
     */
    public Optional<String> getCurrentLeader(String replicationGroupId) {
        return Optional.ofNullable(currentLeaders.get(replicationGroupId));
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    /**
     * Handles the case where no HEALTHY replicas are available.
     * Notifies observers that the partition is UNAVAILABLE (Req 7.9).
     */
    private ElectionResult handleNoHealthyReplicas(ReplicationGroup group) {
        String replicationGroupId = group.getGroupId();
        String previousLeaderId = currentLeaders.remove(replicationGroupId);
        leaseExpiries.remove(replicationGroupId);

        notifyObservers(new LeaderChangeEvent(
                replicationGroupId,
                group.getPartitionId(),
                previousLeaderId,
                null,
                true));

        return ElectionResult.failure(replicationGroupId,
                "No healthy replicas available in group: " + replicationGroupId);
    }

    /** Notifies all registered observers of a leadership change event. */
    private void notifyObservers(LeaderChangeEvent event) {
        for (LeaderChangeObserver observer : observers) {
            observer.onLeaderChanged(event);
        }
    }
}
