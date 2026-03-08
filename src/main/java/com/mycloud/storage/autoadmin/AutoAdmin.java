package com.mycloud.storage.autoadmin;

import com.mycloud.observability.MetricsCollector;
import com.mycloud.storage.dataplane.StorageNodeManager;
import com.mycloud.storage.metadata.MetadataService;
import com.mycloud.storage.metadata.PartitionInfo;
import com.mycloud.storage.model.MetadataPartition;
import com.mycloud.storage.model.Replica;
import com.mycloud.storage.model.ReplicationGroup;
import com.mycloud.storage.model.enums.ReplicaRole;
import com.mycloud.storage.model.enums.ReplicaStatus;
import com.mycloud.storage.model.enums.SplitState;
import com.mycloud.storage.metadata.PartitionMapUpdate;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Monitors partition metrics and executes controlled splits using a template-method workflow.
 */
public final class AutoAdmin {

    private final MetadataService metadataService;
    private final StorageNodeManager storageNodeManager;
    private final List<SplitStrategy> splitStrategies;
    private final PartitionSplitTemplate splitTemplate;
    private final MetricsCollector metricsCollector;
    private final long splitCooldownMs;
    private final ConcurrentHashMap<String, PartitionMetrics> metricsByShard = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, KeyDistribution> distributionsByShard = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> lastSplitAt = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<String> events = new CopyOnWriteArrayList<>();

    public AutoAdmin(MetadataService metadataService,
                     StorageNodeManager storageNodeManager,
                     MetricsCollector metricsCollector) {
        this(metadataService, storageNodeManager, List.of(
                new SizeBasedSplitStrategy(),
                new ThroughputBasedSplitStrategy()
        ), metricsCollector, Duration.ofMinutes(5).toMillis());
    }

    public AutoAdmin(MetadataService metadataService,
                     StorageNodeManager storageNodeManager,
                     List<SplitStrategy> splitStrategies,
                     MetricsCollector metricsCollector,
                     long splitCooldownMs) {
        this(metadataService, storageNodeManager, splitStrategies, metricsCollector, splitCooldownMs, null);
    }

    public AutoAdmin(MetadataService metadataService,
                     StorageNodeManager storageNodeManager,
                     List<SplitStrategy> splitStrategies,
                     MetricsCollector metricsCollector,
                     long splitCooldownMs,
                     PartitionSplitTemplate splitTemplate) {
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.storageNodeManager = Objects.requireNonNull(storageNodeManager, "storageNodeManager must not be null");
        this.splitStrategies = splitStrategies == null || splitStrategies.isEmpty()
                ? List.of(new SizeBasedSplitStrategy(), new ThroughputBasedSplitStrategy())
                : List.copyOf(splitStrategies);
        this.metricsCollector = metricsCollector;
        this.splitCooldownMs = splitCooldownMs;
        this.splitTemplate = splitTemplate == null ? new DefaultPartitionSplitTemplate() : splitTemplate;
    }

    public void recordPartitionMetrics(PartitionMetrics metrics) {
        metricsByShard.put(metrics.shardId(), metrics);
        if (metricsCollector != null) {
            metricsCollector.recordSaturation("storage.partition." + metrics.shardId(),
                    Math.max(metrics.readRequestsPerSecond() / 5_500.0, metrics.writeRequestsPerSecond() / 3_500.0));
        }
    }

    public void recordKeyDistribution(KeyDistribution keyDistribution) {
        distributionsByShard.put(keyDistribution.shardId(), keyDistribution);
    }

    public void monitorPartitions(String bucketId) {
        long now = System.currentTimeMillis();
        for (PartitionInfo partition : metadataService.listPartitions(bucketId)) {
            PartitionMetrics metrics = metricsByShard.get(partition.shardId());
            KeyDistribution distribution = distributionsByShard.get(partition.shardId());
            if (metrics == null || distribution == null || !cooldownElapsed(partition.shardId(), now)) {
                continue;
            }
            for (SplitStrategy strategy : splitStrategies) {
                Optional<String> splitPoint = strategy.chooseSplitPoint(metrics, distribution);
                if (splitPoint.isPresent()) {
                    SplitResult result = splitTemplate.splitPartition(partition, splitPoint.get());
                    lastSplitAt.put(partition.shardId(), now);
                    events.add((result.rolledBack() ? "ROLLBACK" : "SPLIT")
                            + ":" + partition.shardId() + ":" + splitPoint.get());
                    if (metricsCollector != null) {
                        metricsCollector.recordRequest("storage.autoadmin.split");
                    }
                    break;
                }
            }
        }
    }

    public SplitResult splitPartition(String bucketId, String shardId, String splitPoint) {
        PartitionInfo partition = metadataService.findPartitionByShardId(shardId)
                .filter(candidate -> candidate.bucketId().equals(bucketId))
                .orElseThrow(() -> new IllegalArgumentException("Unknown shard " + shardId + " for bucket " + bucketId));
        SplitResult result = splitTemplate.splitPartition(partition, splitPoint);
        lastSplitAt.put(shardId, System.currentTimeMillis());
        return result;
    }

    public List<String> events() {
        return List.copyOf(events);
    }

    private boolean cooldownElapsed(String shardId, long now) {
        long last = lastSplitAt.getOrDefault(shardId, 0L);
        return (now - last) >= splitCooldownMs;
    }

    private final class DefaultPartitionSplitTemplate extends PartitionSplitTemplate {

        @Override
        protected List<MetadataPartition> createChildPartitions(PartitionInfo partition, String splitPoint) {
            if (splitPoint.isBlank() || !partition.covers(splitPoint)) {
                throw new IllegalArgumentException("Split point " + splitPoint + " is outside the partition range");
            }

            String rightStart = splitPoint + '\0';
            if (rightStart.compareTo(partition.rangeEnd()) > 0) {
                throw new IllegalArgumentException("Split point does not produce two valid child ranges");
            }

            MetadataPartition left = new MetadataPartition(
                    partition.bucketId(),
                    partition.rangeStart(),
                    splitPoint,
                    partition.shardId() + "-left",
                    partition.epoch(),
                    SplitState.SPLITTING,
                    buildReplicationGroup(partition.shardId() + "-left")
            );
            MetadataPartition right = new MetadataPartition(
                    partition.bucketId(),
                    rightStart,
                    partition.rangeEnd(),
                    partition.shardId() + "-right",
                    partition.epoch(),
                    SplitState.SPLITTING,
                    buildReplicationGroup(partition.shardId() + "-right")
            );
            return List.of(left, right);
        }

        @Override
        protected void copySnapshot(PartitionInfo partition, List<MetadataPartition> children) {
            events.add("COPY_SNAPSHOT:" + partition.shardId());
        }

        @Override
        protected void tailWal(PartitionInfo partition, List<MetadataPartition> children) {
            events.add("TAIL_WAL:" + partition.shardId());
        }

        @Override
        protected void atomicCutover(PartitionInfo partition, List<MetadataPartition> children) {
            metadataService.updatePartitionMap(partition.bucketId(), new PartitionMapUpdate(
                    partition.shardId(),
                    partition.rangeStart(),
                    partition.toPartition(),
                    PartitionMapUpdate.UpdateType.REMOVE
            ));
            for (MetadataPartition child : children) {
                metadataService.updatePartitionMap(partition.bucketId(), new PartitionMapUpdate(
                        child.shardId(),
                        child.rangeStart(),
                        new MetadataPartition(
                                child.bucketId(),
                                child.rangeStart(),
                                child.rangeEnd(),
                                child.shardId(),
                                child.epoch(),
                                SplitState.NONE,
                                child.replicationGroup()
                        ),
                        PartitionMapUpdate.UpdateType.ADD
                ));
            }
        }

        @Override
        protected void cleanup(PartitionInfo partition, List<MetadataPartition> children) {
            events.add("CLEANUP:" + partition.shardId());
        }

        @Override
        protected void rollback(PartitionInfo partition, List<MetadataPartition> children) {
            for (MetadataPartition child : children) {
                metadataService.updatePartitionMap(partition.bucketId(), new PartitionMapUpdate(
                        child.shardId(),
                        child.rangeStart(),
                        child,
                        PartitionMapUpdate.UpdateType.REMOVE
                ));
            }
            metadataService.updatePartitionMap(partition.bucketId(), new PartitionMapUpdate(
                    partition.shardId(),
                    partition.rangeStart(),
                    partition.toPartition(),
                    PartitionMapUpdate.UpdateType.ADD
            ));
        }

        private ReplicationGroup buildReplicationGroup(String shardId) {
            List<Replica> replicas = new ArrayList<>();
            for (int index = 1; index <= 3; index++) {
                String availabilityZone = "az-" + index;
                String nodeId = shardId + "-node-" + index;
                storageNodeManager.ensureAdapter(nodeId, availabilityZone);
                replicas.add(new Replica(
                        shardId + "-replica-" + index,
                        nodeId,
                        availabilityZone,
                        index == 1 ? ReplicaRole.LEADER : ReplicaRole.FOLLOWER,
                        ReplicaStatus.HEALTHY,
                        0L
                ));
            }
            return new ReplicationGroup(
                    "group-" + UUID.randomUUID(),
                    shardId,
                    replicas,
                    replicas.get(0).replicaId(),
                    1L
            );
        }
    }
}
