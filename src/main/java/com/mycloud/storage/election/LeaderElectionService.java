package com.mycloud.storage.election;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.LockResult;
import com.mycloud.storage.metadata.MetadataService;
import com.mycloud.storage.metadata.PartitionInfo;
import com.mycloud.storage.model.Replica;
import com.mycloud.storage.model.enums.ReplicaStatus;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public final class LeaderElectionService {

    public static final long DEFAULT_LEASE_DURATION_MS = 10_000L;

    private static final String LOCK_KEY_PREFIX = "storage-leader:";

    private final MetadataService metadataService;
    private final LockManager lockManager;
    private final long leaseDurationMs;
    private final ConcurrentHashMap<String, String> currentLeaders = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> leaseExpiries = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<LeaderChangeObserver> observers = new CopyOnWriteArrayList<>();

    public LeaderElectionService(MetadataService metadataService,
                                 LockManager lockManager) {
        this(metadataService, lockManager, DEFAULT_LEASE_DURATION_MS);
    }

    public LeaderElectionService(MetadataService metadataService,
                                 LockManager lockManager,
                                 long leaseDurationMs) {
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager must not be null");
        if (leaseDurationMs <= 0) {
            throw new IllegalArgumentException("leaseDurationMs must be positive");
        }
        this.leaseDurationMs = leaseDurationMs;
    }

    public ElectionResult electLeader(String replicationGroupId) {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");
        PartitionInfo partition = metadataService.findPartitionByGroupId(replicationGroupId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown replication group: " + replicationGroupId));

        List<Replica> healthyReplicas = partition.replicas().stream()
                .filter(replica -> replica.status() == ReplicaStatus.HEALTHY)
                .toList();
        if (healthyReplicas.isEmpty()) {
            String previousLeader = currentLeaders.remove(replicationGroupId);
            leaseExpiries.remove(replicationGroupId);
            notifyObservers(new LeaderChangeEvent(replicationGroupId, partition.shardId(), previousLeader, null, true));
            return ElectionResult.failure(replicationGroupId, "No healthy replicas available");
        }

        Replica candidate = healthyReplicas.stream()
                .max(Comparator.comparingLong(Replica::lastCommittedLSN))
                .orElseThrow();
        LockResult lockResult = lockManager.acquire(
                LOCK_KEY_PREFIX + replicationGroupId,
                candidate.replicaId(),
                leaseDurationMs
        );
        if (!lockResult.acquired()) {
            return ElectionResult.failure(replicationGroupId, lockResult.reason());
        }

        String previousLeader = currentLeaders.put(replicationGroupId, candidate.replicaId());
        leaseExpiries.put(replicationGroupId, lockResult.lease().getExpiresAt());
        metadataService.updateLeader(partition.bucketId(), partition.shardId(), candidate.replicaId());
        notifyObservers(new LeaderChangeEvent(replicationGroupId, partition.shardId(), previousLeader, candidate.replicaId(), false));
        return ElectionResult.success(replicationGroupId, candidate.replicaId(), lockResult.lease().getExpiresAt());
    }

    public boolean renewLease(String replicationGroupId, String leaderId) {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");
        Objects.requireNonNull(leaderId, "leaderId must not be null");
        if (!leaderId.equals(currentLeaders.get(replicationGroupId))) {
            return false;
        }
        boolean renewed = lockManager.renew(LOCK_KEY_PREFIX + replicationGroupId, leaderId, leaseDurationMs);
        if (renewed) {
            leaseExpiries.put(replicationGroupId, System.currentTimeMillis() + leaseDurationMs);
        }
        return renewed;
    }

    public void registerObserver(LeaderChangeObserver observer) {
        observers.add(Objects.requireNonNull(observer, "observer must not be null"));
    }

    public void notifyObservers(LeaderChangeEvent event) {
        for (LeaderChangeObserver observer : observers) {
            observer.onLeaderChanged(event);
        }
    }

    public Optional<String> getCurrentLeader(String replicationGroupId) {
        return Optional.ofNullable(currentLeaders.get(replicationGroupId));
    }

    public boolean isLeaseValid(String replicationGroupId) {
        Long expiry = leaseExpiries.get(replicationGroupId);
        return expiry != null && System.currentTimeMillis() < expiry;
    }
}
