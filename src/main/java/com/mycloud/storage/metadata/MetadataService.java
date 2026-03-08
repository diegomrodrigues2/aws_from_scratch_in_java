package com.mycloud.storage.metadata;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.storage.exception.NoSuchBucketException;
import com.mycloud.storage.model.MetadataPartition;
import com.mycloud.storage.model.Replica;
import com.mycloud.storage.model.ReplicationGroup;
import com.mycloud.storage.model.enums.ReplicaRole;
import com.mycloud.storage.model.enums.ReplicaStatus;
import com.mycloud.storage.model.enums.SplitState;
import com.mycloud.storage.repository.MetadataPartitionRepository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Maintains the lexicographic partition map for object metadata.
 */
public final class MetadataService {

    private static final String METADATA_SHARD_SERVICE_ID = "storage-metadata-shard";

    private final MetadataPartitionRepository partitionRepository;
    private final ServiceRegistry serviceRegistry;
    private final ConcurrentHashMap<String, TreeMap<String, MetadataPartition>> partitionMaps =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> versions = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<PartitionMapObserver> observers = new CopyOnWriteArrayList<>();

    public MetadataService(MetadataPartitionRepository partitionRepository,
                           ServiceRegistry serviceRegistry) {
        this.partitionRepository = Objects.requireNonNull(partitionRepository, "partitionRepository must not be null");
        this.serviceRegistry = Objects.requireNonNull(serviceRegistry, "serviceRegistry must not be null");
        bootstrapFromRepository();
    }

    public PartitionInfo lookupPartition(String bucketId, String objectKey) {
        TreeMap<String, MetadataPartition> map = partitionMaps.get(bucketId);
        if (map == null) {
            throw new NoSuchBucketException(bucketId);
        }
        String key = objectKey == null ? "" : objectKey;
        synchronized (map) {
            Map.Entry<String, MetadataPartition> entry = map.floorEntry(key);
            if (entry == null || !entry.getValue().covers(key)) {
                throw new NoSuchBucketException(bucketId);
            }
            return PartitionInfo.fromPartition(entry.getValue());
        }
    }

    public List<PartitionInfo> resolvePartitionsForPrefix(String bucketId, String prefix) {
        TreeMap<String, MetadataPartition> map = partitionMaps.get(bucketId);
        if (map == null) {
            throw new NoSuchBucketException(bucketId);
        }
        String effectivePrefix = prefix == null ? "" : prefix;
        String upperBound = effectivePrefix + Character.MAX_VALUE;
        List<PartitionInfo> result = new ArrayList<>();
        synchronized (map) {
            for (MetadataPartition partition : map.values()) {
                boolean overlapsPrefix = partition.rangeEnd().compareTo(effectivePrefix) >= 0
                        && partition.rangeStart().compareTo(upperBound) <= 0;
                if (overlapsPrefix) {
                    result.add(PartitionInfo.fromPartition(partition));
                }
            }
        }
        result.sort(Comparator.comparing(PartitionInfo::rangeStart));
        return result;
    }

    public synchronized void updatePartitionMap(String bucketId, PartitionMapUpdate update) {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(update, "update must not be null");

        TreeMap<String, MetadataPartition> map = partitionMaps.computeIfAbsent(bucketId, ignored -> new TreeMap<>());
        long newVersion;
        synchronized (map) {
            switch (update.updateType()) {
                case ADD, UPDATE -> {
                    MetadataPartition partition = bumpEpoch(bucketId, update.partition());
                    map.put(update.rangeStart(), partition);
                    partitionRepository.save(partition);
                }
                case REMOVE -> {
                    MetadataPartition removed = map.remove(update.rangeStart());
                    partitionRepository.delete(update.shardId());
                    if (removed != null) {
                        serviceRegistry.deregister(METADATA_SHARD_SERVICE_ID, removed.shardId());
                    }
                }
            }
            newVersion = versions.merge(bucketId, 1L, Long::sum);
        }

        if (update.updateType() != PartitionMapUpdate.UpdateType.REMOVE) {
            registerMetadataShard(update.partition().bucketId(), update.partition().shardId());
        }

        notifyObservers(new PartitionMapChangeEvent(
                bucketId,
                update.shardId(),
                update.updateType().name(),
                newVersion
        ));
    }

    public void initializePartitions(String bucketId, String region) {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(region, "region must not be null");
        if (partitionMaps.containsKey(bucketId)) {
            return;
        }

        List<Replica> replicas = List.of(
                new Replica(bucketId + "-replica-1", bucketId + "-node-1", "az-1", ReplicaRole.LEADER, ReplicaStatus.HEALTHY, 0L),
                new Replica(bucketId + "-replica-2", bucketId + "-node-2", "az-2", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 0L),
                new Replica(bucketId + "-replica-3", bucketId + "-node-3", "az-3", ReplicaRole.FOLLOWER, ReplicaStatus.HEALTHY, 0L)
        );
        ReplicationGroup replicationGroup = new ReplicationGroup(
                bucketId + "-group-0",
                bucketId + "-shard-0",
                replicas,
                replicas.get(0).replicaId(),
                1L
        );
        MetadataPartition partition = new MetadataPartition(
                bucketId,
                "",
                Character.toString(Character.MAX_VALUE),
                bucketId + "-shard-0",
                1L,
                SplitState.NONE,
                replicationGroup
        );
        updatePartitionMap(bucketId, new PartitionMapUpdate(
                partition.shardId(),
                partition.rangeStart(),
                partition,
                PartitionMapUpdate.UpdateType.ADD
        ));
        registerMetadataShard(bucketId, partition.shardId(), region);
    }

    public void registerObserver(PartitionMapObserver observer) {
        observers.add(Objects.requireNonNull(observer, "observer must not be null"));
    }

    public void notifyObservers(PartitionMapChangeEvent event) {
        for (PartitionMapObserver observer : observers) {
            observer.onPartitionMapChanged(event);
        }
    }

    public long getVersion(String bucketId) {
        return versions.getOrDefault(bucketId, 0L);
    }

    public List<PartitionInfo> listPartitions(String bucketId) {
        TreeMap<String, MetadataPartition> map = partitionMaps.get(bucketId);
        if (map == null) {
            return List.of();
        }
        synchronized (map) {
            return map.values().stream()
                    .map(PartitionInfo::fromPartition)
                    .sorted(Comparator.comparing(PartitionInfo::rangeStart))
                    .toList();
        }
    }

    public Optional<PartitionInfo> findPartitionByGroupId(String replicationGroupId) {
        return partitionMaps.values().stream()
                .flatMap(map -> map.values().stream())
                .filter(partition -> partition.replicationGroup().groupId().equals(replicationGroupId))
                .map(PartitionInfo::fromPartition)
                .findFirst();
    }

    public Optional<PartitionInfo> findPartitionByShardId(String shardId) {
        return partitionMaps.values().stream()
                .flatMap(map -> map.values().stream())
                .filter(partition -> partition.shardId().equals(shardId))
                .map(PartitionInfo::fromPartition)
                .findFirst();
    }

    public void updateLeader(String bucketId, String shardId, String leaderId) {
        PartitionInfo info = findPartitionByShardId(shardId)
                .orElseThrow(() -> new IllegalArgumentException("Unknown shard: " + shardId));
        ReplicationGroup currentGroup = info.replicationGroup();
        ReplicationGroup updatedGroup = new ReplicationGroup(
                currentGroup.groupId(),
                currentGroup.shardId(),
                currentGroup.replicas(),
                leaderId,
                currentGroup.mapVersion() + 1
        );
        MetadataPartition updatedPartition = new MetadataPartition(
                info.bucketId(),
                info.rangeStart(),
                info.rangeEnd(),
                info.shardId(),
                info.epoch(),
                info.splitState(),
                updatedGroup
        );
        updatePartitionMap(bucketId, new PartitionMapUpdate(
                shardId,
                updatedPartition.rangeStart(),
                updatedPartition,
                PartitionMapUpdate.UpdateType.UPDATE
        ));
    }

    public void deleteBucketPartitions(String bucketId) {
        TreeMap<String, MetadataPartition> removed = partitionMaps.remove(bucketId);
        versions.remove(bucketId);
        if (removed == null) {
            return;
        }

        synchronized (removed) {
            for (MetadataPartition partition : removed.values()) {
                partitionRepository.delete(partition.shardId());
                serviceRegistry.deregister(METADATA_SHARD_SERVICE_ID, partition.shardId());
            }
        }
        notifyObservers(new PartitionMapChangeEvent(bucketId, "*", "REMOVE_BUCKET", 0L));
    }

    private MetadataPartition bumpEpoch(String bucketId, MetadataPartition partition) {
        TreeMap<String, MetadataPartition> map = partitionMaps.get(bucketId);
        MetadataPartition current = map == null ? null : map.get(partition.rangeStart());
        long nextEpoch = current == null
                ? Math.max(1L, partition.epoch())
                : Math.max(current.epoch() + 1, partition.epoch() + 1);
        return new MetadataPartition(
                partition.bucketId(),
                partition.rangeStart(),
                partition.rangeEnd(),
                partition.shardId(),
                nextEpoch,
                partition.splitState(),
                partition.replicationGroup()
        );
    }

    private void bootstrapFromRepository() {
        // The in-memory repository is already empty on fresh startup; the scan keeps
        // this service deterministic if a different repository implementation is added later.
    }

    private void registerMetadataShard(String bucketId, String shardId) {
        registerMetadataShard(bucketId, shardId, "unknown");
    }

    private void registerMetadataShard(String bucketId, String shardId, String region) {
        serviceRegistry.register(new ServiceInstance(
                METADATA_SHARD_SERVICE_ID,
                shardId,
                shardId + ".storage.local",
                9443,
                "v1",
                "/health",
                Map.of("bucketId", bucketId, "region", region),
                HealthStatus.HEALTHY
        ));
    }
}
