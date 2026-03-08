package com.mycloud.dynamodb.metadata;

import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.dynamodb.exception.ResourceNotFoundException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory metadata service (MemDS) that maintains the PartitionMap for all tables.
 *
 * <p>Each table's partition map is a {@code TreeMap<Long, PartitionInfo>} keyed by
 * key-range start boundary, enabling O(log N) lookup via {@code floorEntry(hash)}.
 *
 * <p>Implements the GoF Observer pattern to proactively notify RequestRouters
 * of partition map changes so they can invalidate their local caches.
 *
 * <p>Integrates with {@link ServiceRegistry} for storage node registration/deregistration.
 *
 * Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7
 */
public class MetadataService {

    private static final String STORAGE_NODE_SERVICE_ID = "dynamodb-storage-node";

    /** Outer key: tableId; inner TreeMap key: keyRangeStart → PartitionInfo. */
    private final ConcurrentHashMap<String, TreeMap<Long, PartitionInfo>> partitionMaps =
            new ConcurrentHashMap<>();

    /** Per-table partition map version, incremented on every update. */
    private final ConcurrentHashMap<String, Long> versions = new ConcurrentHashMap<>();

    private final CopyOnWriteArrayList<PartitionMapObserver> observers =
            new CopyOnWriteArrayList<>();

    private final ServiceRegistry serviceRegistry;

    public MetadataService(ServiceRegistry serviceRegistry) {
        this.serviceRegistry = serviceRegistry;
    }

    // ── Partition lookup ──────────────────────────────────────────────────────

    /**
     * Resolves the partition that covers the given hash for the specified table.
     *
     * <p>Uses {@code TreeMap.floorEntry(hash)} to find the partition whose key-range
     * start is the largest value ≤ hash, achieving O(log N) resolution.
     *
     * @param tableId          the table identifier
     * @param partitionKeyHash the hash of the partition key
     * @return the PartitionInfo covering the hash
     * @throws ResourceNotFoundException if the table has no partition map registered
     */
    public PartitionInfo lookupPartition(String tableId, long partitionKeyHash) {
        TreeMap<Long, PartitionInfo> map = partitionMaps.get(tableId);
        if (map == null) {
            throw new ResourceNotFoundException("Table not found in MetadataService: " + tableId);
        }
        synchronized (map) {
            Map.Entry<Long, PartitionInfo> entry = map.floorEntry(partitionKeyHash);
            if (entry == null) {
                throw new ResourceNotFoundException(
                        "No partition covers hash " + partitionKeyHash + " for table: " + tableId);
            }
            return entry.getValue();
        }
    }

    // ── Partition map updates ─────────────────────────────────────────────────

    /**
     * Atomically applies an update to the partition map for the given table,
     * increments the version, and notifies all registered observers.
     *
     * @param tableId the table identifier
     * @param update  the update to apply (ADD/UPDATE → put; REMOVE → remove)
     */
    public void updatePartitionMap(String tableId, PartitionMapUpdate update) {
        TreeMap<Long, PartitionInfo> map = partitionMaps.computeIfAbsent(
                tableId, id -> new TreeMap<>());

        long newVersion;
        synchronized (map) {
            switch (update.getUpdateType()) {
                case ADD:
                case UPDATE:
                    map.put(update.getKeyRangeStart(), update.getPartitionInfo());
                    break;
                case REMOVE:
                    map.remove(update.getKeyRangeStart());
                    break;
            }
            newVersion = versions.merge(tableId, 1L, Long::sum);
        }

        notifyObservers(new PartitionMapChangeEvent(
                tableId,
                update.getPartitionId(),
                update.getUpdateType().name(),
                newVersion));
    }

    // ── Observer management ───────────────────────────────────────────────────

    /**
     * Registers an observer to be notified on every partition map change.
     *
     * @param observer the observer to add
     */
    public void registerObserver(PartitionMapObserver observer) {
        observers.add(observer);
    }

    /**
     * Notifies all registered observers of a partition map change event.
     *
     * @param event the change event
     */
    public void notifyObservers(PartitionMapChangeEvent event) {
        for (PartitionMapObserver observer : observers) {
            observer.onPartitionMapChanged(event);
        }
    }

    // ── Storage node registration ─────────────────────────────────────────────

    /**
     * Registers a storage node in the Service Discovery registry.
     *
     * @param instance the ServiceInstance representing the storage node
     */
    public void registerStorageNode(ServiceInstance instance) {
        serviceRegistry.register(instance);
    }

    /**
     * Deregisters a storage node from the Service Discovery registry.
     *
     * @param nodeId the instance ID of the storage node to deregister
     */
    public void deregisterStorageNode(String nodeId) {
        serviceRegistry.deregister(STORAGE_NODE_SERVICE_ID, nodeId);
    }

    // ── Utility ───────────────────────────────────────────────────────────────

    /**
     * Returns the current partition map version for the given table.
     *
     * @param tableId the table identifier
     * @return the current version, or 0 if the table has no entries yet
     */
    public long getVersion(String tableId) {
        return versions.getOrDefault(tableId, 0L);
    }

    /**
     * Returns all PartitionInfo entries for the given table, ordered by key-range start.
     *
     * @param tableId the table identifier
     * @return ordered list of partition infos, or empty list if table not found
     */
    public List<PartitionInfo> listPartitions(String tableId) {
        TreeMap<Long, PartitionInfo> map = partitionMaps.get(tableId);
        if (map == null) {
            return List.of();
        }
        synchronized (map) {
            return new ArrayList<>(map.values());
        }
    }
}
