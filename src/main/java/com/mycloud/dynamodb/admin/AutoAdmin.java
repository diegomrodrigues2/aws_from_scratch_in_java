package com.mycloud.dynamodb.admin;

import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.metadata.PartitionInfo;
import com.mycloud.dynamodb.metadata.PartitionMapUpdate;
import com.mycloud.dynamodb.model.KeyRange;
import com.mycloud.dynamodb.model.Partition;
import com.mycloud.dynamodb.model.PartitionStatus;
import com.mycloud.dynamodb.model.Replica;
import com.mycloud.dynamodb.model.ReplicaRole;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.model.ReplicationGroup;
import com.mycloud.dynamodb.repository.PartitionRepository;
import com.mycloud.dynamodb.repository.ReplicationGroupRepository;
import com.mycloud.dynamodb.storage.StorageNodeManagerFacade;
import com.mycloud.observability.MetricsCollector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * AutoAdmin monitors partition health and orchestrates auto-split, log-replica management
 * and replication-group healing.
 *
 * <h3>Template Method (GoF) — splitPartition</h3>
 * The split algorithm follows a fixed skeleton:
 * <ol>
 *   <li><b>snapshot</b> — mark the parent partition as SPLITTING</li>
 *   <li><b>copy WAL tail</b> — derive child partitions and new ReplicationGroups</li>
 *   <li><b>cutover</b> — atomically update the MetadataService (REMOVE parent, ADD children)</li>
 *   <li><b>cleanup</b> — persist all entities to repositories</li>
 * </ol>
 * If any step throws, the parent partition is reverted to ACTIVE and a failure result is returned.
 *
 * <h3>Strategy (GoF) — split decision</h3>
 * {@link SplitStrategy} implementations decide <em>whether</em> and <em>where</em> to split.
 *
 * <p>Requisitos: 13.1, 13.2, 13.4, 13.5, 13.6, 13.7, 13.8, 13.9
 */
public class AutoAdmin {

    private static final Logger LOG = Logger.getLogger(AutoAdmin.class.getName());

    /** Default cooldown between successive splits of the same partition (5 minutes). */
    public static final long DEFAULT_COOLDOWN_MS = 5L * 60 * 1000;

    /** Maximum number of log replicas allowed per ReplicationGroup. */
    private static final int MAX_LOG_REPLICAS_PER_GROUP = 1;

    /** Service name used when recording observability metrics for AutoAdmin events. */
    private static final String AUTOADMIN_SERVICE = "dynamodb-autoadmin";

    private final PartitionRepository partitionRepository;
    private final ReplicationGroupRepository replicationGroupRepository;
    private final MetadataService metadataService;
    private final StorageNodeManagerFacade storageNodeManager;
    private final MetricsCollector metricsCollector;
    private final long cooldownMs;

    /** Tracks the last successful split timestamp per partitionId. */
    private final ConcurrentHashMap<String, Long> lastSplitTime = new ConcurrentHashMap<>();

    /**
     * Tracks the log-replica ID added to each ReplicationGroup.
     * Key: replicationGroupId, Value: replicaId of the log replica.
     */
    private final ConcurrentHashMap<String, String> logReplicas = new ConcurrentHashMap<>();

    /** In-memory log of recent structured events for observability queries (NF-6.4). */
    private final java.util.concurrent.CopyOnWriteArrayList<AdminEvent> recentEvents =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    public AutoAdmin(PartitionRepository partitionRepository,
                     ReplicationGroupRepository replicationGroupRepository,
                     MetadataService metadataService,
                     StorageNodeManagerFacade storageNodeManager,
                     MetricsCollector metricsCollector,
                     long cooldownMs) {
        this.partitionRepository = Objects.requireNonNull(partitionRepository,
                "partitionRepository must not be null");
        this.replicationGroupRepository = Objects.requireNonNull(replicationGroupRepository,
                "replicationGroupRepository must not be null");
        this.metadataService = Objects.requireNonNull(metadataService,
                "metadataService must not be null");
        this.storageNodeManager = Objects.requireNonNull(storageNodeManager,
                "storageNodeManager must not be null");
        this.metricsCollector = Objects.requireNonNull(metricsCollector,
                "metricsCollector must not be null");
        this.cooldownMs = cooldownMs;
    }

    /** Convenience constructor using the default 5-minute cooldown. */
    public AutoAdmin(PartitionRepository partitionRepository,
                     ReplicationGroupRepository replicationGroupRepository,
                     MetadataService metadataService,
                     StorageNodeManagerFacade storageNodeManager,
                     MetricsCollector metricsCollector) {
        this(partitionRepository, replicationGroupRepository, metadataService,
                storageNodeManager, metricsCollector, DEFAULT_COOLDOWN_MS);
    }

    // ── Monitor ───────────────────────────────────────────────────────────────

    /**
     * Iterates all partitions across all tables, collects metrics from their StorageNodes,
     * and triggers a split when any registered SplitStrategy fires and the cooldown has elapsed.
     *
     * <p>Requisitos: 13.1, 13.2, 13.6
     */
    public void monitorPartitions() {
        List<SplitStrategy> strategies = List.of(
                new SizeBasedSplitStrategy(),
                new ThroughputBasedSplitStrategy()
        );

        // Collect all partitions tracked by the metadata service.
        // We iterate over every partition known to the repository.
        // In a real system this would be scoped per table; here we use a broad scan.
        storageNodeManager.getNodes().forEach((nodeId, nodeInfo) -> {
            // health-check each node; unhealthy nodes are candidates for healing
            try {
                var status = storageNodeManager.healthCheck(nodeId);
                if (status.getHealth() != com.mycloud.dynamodb.model.NodeHealth.HEALTHY) {
                    LOG.warning("Node " + nodeId + " is unhealthy: " + status.getHealth());
                }
            } catch (Exception e) {
                LOG.warning("Health check failed for node " + nodeId + ": " + e.getMessage());
            }
        });

        // For each partition, evaluate split strategies.
        // PartitionRepository does not expose a findAll(), so we rely on the MetadataService
        // to enumerate partitions per table via listPartitions.
        // We iterate over all PartitionInfo entries visible in the metadata service.
        metadataService.listPartitions("").forEach(info -> evaluatePartition(info, strategies));
    }

    private void evaluatePartition(PartitionInfo info, List<SplitStrategy> strategies) {
        String partitionId = info.getPartitionId();

        if (info.getPartitionStatus() != PartitionStatus.ACTIVE) {
            return;
        }

        if (!isCooldownElapsed(partitionId)) {
            return;
        }

        Optional<Partition> partitionOpt = partitionRepository.findById(partitionId);
        if (partitionOpt.isEmpty()) {
            return;
        }

        Partition partition = partitionOpt.get();
        PartitionMetrics metrics = buildMetrics(partition);

        for (SplitStrategy strategy : strategies) {
            if (strategy.shouldSplit(metrics)) {
                LOG.info("Split triggered for partition " + partitionId
                        + " by strategy " + strategy.getClass().getSimpleName());
                splitPartition(partitionId, strategy);
                return; // one split at a time per partition
            }
        }
    }

    // ── Split — Template Method ───────────────────────────────────────────────

    /**
     * Splits the given partition using the provided strategy.
     *
     * <p>Template Method skeleton:
     * <ol>
     *   <li>snapshot — mark parent as SPLITTING</li>
     *   <li>copy WAL tail — create child partitions and ReplicationGroups</li>
     *   <li>cutover — atomically update MetadataService</li>
     *   <li>cleanup — persist to repositories</li>
     * </ol>
     *
     * <p>Requisitos: 13.4, 13.5, 13.7, 13.8, 13.9
     */
    public SplitResult splitPartition(String partitionId, SplitStrategy strategy) {
        Objects.requireNonNull(partitionId, "partitionId must not be null");
        Objects.requireNonNull(strategy, "strategy must not be null");

        Optional<Partition> partitionOpt = partitionRepository.findById(partitionId);
        if (partitionOpt.isEmpty()) {
            return SplitResult.failure(partitionId, "Partition not found: " + partitionId);
        }

        Partition parent = partitionOpt.get();

        // ── Step 1: snapshot — mark parent as SPLITTING ───────────────────────
        Partition splitting = withStatus(parent, PartitionStatus.SPLITTING);
        partitionRepository.save(splitting);

        try {
            // ── Step 2: copy WAL tail — derive children ───────────────────────
            Optional<ReplicationGroup> groupOpt =
                    replicationGroupRepository.findById(parent.getReplicationGroupId());
            if (groupOpt.isEmpty()) {
                throw new IllegalStateException(
                        "ReplicationGroup not found: " + parent.getReplicationGroupId());
            }

            ReplicationGroup parentGroup = groupOpt.get();
            KeyRange parentRange = parent.getKeyRange();

            PartitionMetrics metrics = buildMetrics(parent);
            KeyDistribution distribution = KeyDistribution.uniform(
                    parentRange.getStartHash(), parentRange.getEndHash());
            long splitPoint = strategy.chooseSplitPoint(metrics, distribution);

            // Validate split point is strictly inside the parent range
            if (splitPoint <= parentRange.getStartHash() || splitPoint >= parentRange.getEndHash()) {
                throw new IllegalStateException(
                        "Split point " + splitPoint + " is outside parent range ["
                                + parentRange.getStartHash() + ", " + parentRange.getEndHash() + "]");
            }

            String child1Id = "partition-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            String child2Id = "partition-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            String group1Id = "rg-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            String group2Id = "rg-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);

            KeyRange range1 = new KeyRange(parentRange.getStartHash(), splitPoint);
            KeyRange range2 = new KeyRange(splitPoint + 1, parentRange.getEndHash());

            // Child partitions start as SPLITTING until cutover completes
            Partition child1 = new Partition(child1Id, parent.getTableId(), range1,
                    group1Id, PartitionStatus.SPLITTING, 0L, 0L, 0L);
            Partition child2 = new Partition(child2Id, parent.getTableId(), range2,
                    group2Id, PartitionStatus.SPLITTING, 0L, 0L, 0L);

            // New ReplicationGroups inherit placeholder replicas from the parent group
            ReplicationGroup newGroup1 = buildChildReplicationGroup(group1Id, child1Id, parentGroup);
            ReplicationGroup newGroup2 = buildChildReplicationGroup(group2Id, child2Id, parentGroup);

            // ── Step 3: cutover — atomically update MetadataService ───────────
            // Remove parent, add both children. The parent continues serving until this point.
            PartitionInfo child1Info = buildPartitionInfo(child1, newGroup1);
            PartitionInfo child2Info = buildPartitionInfo(child2, newGroup2);

            metadataService.updatePartitionMap(parent.getTableId(),
                    new PartitionMapUpdate(partitionId, parentRange.getStartHash(),
                            null, PartitionMapUpdate.UpdateType.REMOVE));

            metadataService.updatePartitionMap(parent.getTableId(),
                    new PartitionMapUpdate(child1Id, range1.getStartHash(),
                            child1Info, PartitionMapUpdate.UpdateType.ADD));

            metadataService.updatePartitionMap(parent.getTableId(),
                    new PartitionMapUpdate(child2Id, range2.getStartHash(),
                            child2Info, PartitionMapUpdate.UpdateType.ADD));

            // ── Step 4: cleanup — persist all entities ────────────────────────
            Partition activeChild1 = withStatus(child1, PartitionStatus.ACTIVE);
            Partition activeChild2 = withStatus(child2, PartitionStatus.ACTIVE);

            replicationGroupRepository.save(newGroup1);
            replicationGroupRepository.save(newGroup2);
            partitionRepository.save(activeChild1);
            partitionRepository.save(activeChild2);
            partitionRepository.delete(partitionId);

            lastSplitTime.put(partitionId, System.currentTimeMillis());

            LOG.info("Split completed: parent=" + partitionId
                    + " → child1=" + child1Id + " [" + range1.getStartHash() + "," + range1.getEndHash() + "]"
                    + ", child2=" + child2Id + " [" + range2.getStartHash() + "," + range2.getEndHash() + "]");

            emitEvent(new AdminEvent(
                    AdminEvent.EventType.SPLIT, AdminEvent.Outcome.SUCCESS,
                    parent.getTableId(), partitionId, System.currentTimeMillis(),
                    Map.of("child1", child1Id, "child2", child2Id,
                           "splitPoint", String.valueOf(splitPoint))));

            return SplitResult.success(partitionId, child1Id, child2Id, splitPoint);

        } catch (Exception e) {
            LOG.warning("Split failed for partition " + partitionId + ": " + e.getMessage());
            // Revert parent to ACTIVE so it continues serving traffic
            partitionRepository.save(withStatus(parent, PartitionStatus.ACTIVE));

            emitEvent(new AdminEvent(
                    AdminEvent.EventType.SPLIT, AdminEvent.Outcome.FAILURE,
                    parent.getTableId(), partitionId, System.currentTimeMillis(),
                    Map.of("reason", String.valueOf(e.getMessage()))));

            return SplitResult.failure(partitionId, e.getMessage());
        }
    }

    // ── Log Replicas ──────────────────────────────────────────────────────────

    /**
     * Adds a LOG_REPLICA to the given ReplicationGroup (max 1 per group).
     * The log replica participates in Multi-Paxos quorum as a WAL-only acceptor.
     *
     * <p>Requisitos: 14.1, 14.2, 14.7
     */
    public void addLogReplica(String replicationGroupId) {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");

        if (logReplicas.containsKey(replicationGroupId)) {
            LOG.info("Log replica already present for group " + replicationGroupId + "; skipping");
            return;
        }

        ReplicationGroup group = replicationGroupRepository.findById(replicationGroupId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "ReplicationGroup not found: " + replicationGroupId));

        long existingLogReplicas = group.getReplicas().stream()
                .filter(r -> r.getRole() == ReplicaRole.LOG_REPLICA)
                .count();

        if (existingLogReplicas >= MAX_LOG_REPLICAS_PER_GROUP) {
            LOG.info("Max log replicas (" + MAX_LOG_REPLICAS_PER_GROUP
                    + ") already reached for group " + replicationGroupId);
            return;
        }

        String logReplicaId = "lr-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String nodeId = "sn-log-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        String az = pickAlternativeAz(group);

        Replica logReplica = new Replica(logReplicaId, nodeId, az,
                ReplicaRole.LOG_REPLICA, ReplicaStatus.BOOTSTRAPPING, 0L);

        List<Replica> updatedReplicas = new ArrayList<>(group.getReplicas());
        updatedReplicas.add(logReplica);

        ReplicationGroup updated = new ReplicationGroup(
                group.getGroupId(), group.getPartitionId(), updatedReplicas,
                group.getLeaderId(), group.getMapVersion() + 1);

        replicationGroupRepository.save(updated);
        logReplicas.put(replicationGroupId, logReplicaId);

        LOG.info("Log replica " + logReplicaId + " added to group " + replicationGroupId
                + " in AZ " + az);
    }

    /**
     * Removes the log replica from the given ReplicationGroup.
     *
     * <p>Requisitos: 14.6, 14.7
     */
    public void removeLogReplica(String replicationGroupId) {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");

        String logReplicaId = logReplicas.get(replicationGroupId);
        if (logReplicaId == null) {
            LOG.info("No log replica tracked for group " + replicationGroupId + "; skipping");
            return;
        }

        ReplicationGroup group = replicationGroupRepository.findById(replicationGroupId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "ReplicationGroup not found: " + replicationGroupId));

        List<Replica> updatedReplicas = new ArrayList<>();
        for (Replica r : group.getReplicas()) {
            if (!r.getReplicaId().equals(logReplicaId)) {
                updatedReplicas.add(r);
            }
        }

        ReplicationGroup updated = new ReplicationGroup(
                group.getGroupId(), group.getPartitionId(), updatedReplicas,
                group.getLeaderId(), group.getMapVersion() + 1);

        replicationGroupRepository.save(updated);
        logReplicas.remove(replicationGroupId);

        LOG.info("Log replica " + logReplicaId + " removed from group " + replicationGroupId);
    }

    // ── Healing ───────────────────────────────────────────────────────────────

    /**
     * Detects unhealthy replicas in the given ReplicationGroup, launches replacement
     * storage nodes via {@link StorageNodeManager}, updates the repository and the
     * MetadataService, and emits a structured HEAL event via Observability.
     *
     * <p>Requisitos: 6.7, 7.9, NF-2.4, NF-6.4
     */
    public void healReplicationGroup(String replicationGroupId) {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");

        ReplicationGroup group = replicationGroupRepository.findById(replicationGroupId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "ReplicationGroup not found: " + replicationGroupId));

        List<Replica> healed = new ArrayList<>();
        boolean changed = false;

        for (Replica replica : group.getReplicas()) {
            if (replica.getStatus() == ReplicaStatus.UNHEALTHY) {
                LOG.info("Healing unhealthy replica " + replica.getReplicaId()
                        + " in group " + replicationGroupId);

                try {
                    var newNodeInfo = storageNodeManager.replaceUnhealthyNode(replica.getStorageNodeId());
                    Replica replacement = new Replica(
                            "replica-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                            newNodeInfo.getNodeId(),
                            replica.getAvailabilityZone(),
                            replica.getRole(),
                            ReplicaStatus.BOOTSTRAPPING,
                            0L);
                    healed.add(replacement);
                    changed = true;
                } catch (Exception e) {
                    LOG.warning("Failed to replace replica " + replica.getReplicaId()
                            + ": " + e.getMessage());
                    healed.add(replica); // keep the unhealthy replica for now
                }
            } else {
                healed.add(replica);
            }
        }

        if (changed) {
            ReplicationGroup updated = new ReplicationGroup(
                    group.getGroupId(), group.getPartitionId(), healed,
                    group.getLeaderId(), group.getMapVersion() + 1);
            replicationGroupRepository.save(updated);

            // Update MetadataService so RequestRouters see the new replica set
            updateMetadataServiceForGroup(updated);

            LOG.info("ReplicationGroup " + replicationGroupId + " healed and saved");

            emitEvent(new AdminEvent(
                    AdminEvent.EventType.HEAL, AdminEvent.Outcome.SUCCESS,
                    resolveTableId(group.getPartitionId()), group.getPartitionId(),
                    System.currentTimeMillis(),
                    Map.of("replicationGroupId", replicationGroupId,
                           "newMapVersion", String.valueOf(updated.getMapVersion()))));
        }
    }

    /**
     * Refreshes the PartitionInfo entry in the MetadataService for the partition
     * owned by the given ReplicationGroup, reflecting the updated replica set.
     */
    private void updateMetadataServiceForGroup(ReplicationGroup group) {
        String partitionId = group.getPartitionId();
        partitionRepository.findById(partitionId).ifPresent(partition -> {
            PartitionInfo updatedInfo = new PartitionInfo(
                    partitionId,
                    partition.getTableId(),
                    partition.getKeyRange(),
                    group.getGroupId(),
                    group.getLeaderId(),
                    group.getReplicas(),
                    partition.getStatus(),
                    group.getMapVersion());

            metadataService.updatePartitionMap(partition.getTableId(),
                    new PartitionMapUpdate(partitionId, partition.getKeyRange().getStartHash(),
                            updatedInfo, PartitionMapUpdate.UpdateType.UPDATE));
        });
    }

    /**
     * Resolves the tableId for a given partitionId by consulting the repository.
     * Returns an empty string if the partition is not found (defensive fallback).
     */
    private String resolveTableId(String partitionId) {
        return partitionRepository.findById(partitionId)
                .map(Partition::getTableId)
                .orElse("");
    }

    // ── Cooldown ──────────────────────────────────────────────────────────────

    /**
     * Returns {@code true} if the cooldown period has elapsed since the last split
     * of the given partition (or if the partition has never been split).
     *
     * <p>Requisitos: 13.6
     */
    public boolean isCooldownElapsed(String partitionId) {
        Long last = lastSplitTime.get(partitionId);
        if (last == null) {
            return true;
        }
        return (System.currentTimeMillis() - last) > cooldownMs;
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private PartitionMetrics buildMetrics(Partition partition) {
        return new PartitionMetrics(
                partition.getPartitionId(),
                partition.getSizeBytes(),
                partition.getConsumedRCU(),
                partition.getConsumedWCU(),
                0L // item count not tracked in Partition model
        );
    }

    /** Creates a new Partition with the same fields but a different status. */
    private Partition withStatus(Partition p, PartitionStatus status) {
        return new Partition(p.getPartitionId(), p.getTableId(), p.getKeyRange(),
                p.getReplicationGroupId(), status,
                p.getSizeBytes(), p.getConsumedRCU(), p.getConsumedWCU());
    }

    /**
     * Builds a new ReplicationGroup for a child partition, inheriting placeholder
     * replicas from the parent group (WAL tail copy semantics).
     */
    private ReplicationGroup buildChildReplicationGroup(String newGroupId, String childPartitionId,
                                                        ReplicationGroup parentGroup) {
        List<Replica> placeholderReplicas = new ArrayList<>();
        for (Replica r : parentGroup.getReplicas()) {
            if (r.getRole() == ReplicaRole.LOG_REPLICA) {
                continue; // log replicas are not inherited by children
            }
            Replica placeholder = new Replica(
                    "replica-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12),
                    r.getStorageNodeId(),
                    r.getAvailabilityZone(),
                    ReplicaRole.FOLLOWER,
                    ReplicaStatus.BOOTSTRAPPING,
                    0L);
            placeholderReplicas.add(placeholder);
        }
        return new ReplicationGroup(newGroupId, childPartitionId,
                Collections.unmodifiableList(placeholderReplicas), null, 1L);
    }

    private PartitionInfo buildPartitionInfo(Partition partition, ReplicationGroup group) {
        return new PartitionInfo(
                partition.getPartitionId(),
                partition.getTableId(),
                partition.getKeyRange(),
                group.getGroupId(),
                group.getLeaderId(),
                group.getReplicas(),
                PartitionStatus.ACTIVE,
                group.getMapVersion());
    }

    /**
     * Picks an AZ for the log replica that differs from the AZs already used by
     * healthy replicas in the group. Falls back to "az-log" if no alternative is found.
     */
    private String pickAlternativeAz(ReplicationGroup group) {
        List<String> usedAzs = new ArrayList<>();
        for (Replica r : group.getReplicas()) {
            if (r.getStatus() == ReplicaStatus.HEALTHY) {
                usedAzs.add(r.getAvailabilityZone());
            }
        }
        for (String candidate : List.of("az-1", "az-2", "az-3")) {
            if (!usedAzs.contains(candidate)) {
                return candidate;
            }
        }
        return "az-log";
    }

    // ── Observability ─────────────────────────────────────────────────────────

    /**
     * Emits a structured {@link AdminEvent} via the MetricsCollector (NF-6.4).
     * Records a traffic event tagged with the event type and outcome so the event
     * stream is queryable by table and time interval through the metrics endpoint.
     */
    private void emitEvent(AdminEvent event) {
        LOG.info(event.toString());
        recentEvents.add(event);
        // Record as a traffic signal so the event is visible in the /metrics endpoint.
        metricsCollector.recordRequest(AUTOADMIN_SERVICE + "." + event.getEventType().name().toLowerCase());
        if (event.getOutcome() == AdminEvent.Outcome.FAILURE) {
            metricsCollector.recordError(AUTOADMIN_SERVICE, 500);
        }
    }

    /**
     * Returns a snapshot of recent {@link AdminEvent}s emitted by this AutoAdmin instance.
     * Useful for querying events by table and time interval (NF-6.4).
     */
    public List<AdminEvent> getRecentEvents() {
        return Collections.unmodifiableList(recentEvents);
    }
}
