package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import com.mycloud.dynamodb.model.WALEntry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * In-memory mock implementation of {@link StorageNodeAdapter} for tests.
 *
 * <p>Simulates a WAL (append-only list with LSN = index + 1) and a B-Tree
 * (nested {@link TreeMap}) for key-value storage. Supports configurable
 * failure injection and crash recovery via WAL replay.
 *
 * <p>Satisfies Requirements 6.2, 6.3, 6.4, 6.10.
 */
public class MockStorageNodeAdapter implements StorageNodeAdapter {

    private final String nodeId;
    private final String availabilityZone;
    private final long startTimeMs;

    /** Append-only WAL. LSN = index + 1. */
    private final List<WALEntry> wal = new ArrayList<>();

    /**
     * B-Tree simulation: outer key = partitionKey,
     * inner TreeMap key = sortKey (empty string "" for tables without sort key),
     * value = item attributes.
     */
    private final TreeMap<String, TreeMap<String, Map<String, AttributeValue>>> btree = new TreeMap<>();

    private FailureMode failureMode = FailureMode.NONE;

    /** LSN recorded at the last checkpoint call. */
    private long checkpointLSN = 0;

    public MockStorageNodeAdapter(String nodeId, String availabilityZone) {
        this.nodeId = nodeId;
        this.availabilityZone = availabilityZone;
        this.startTimeMs = System.currentTimeMillis();
    }

    // -------------------------------------------------------------------------
    // Failure injection
    // -------------------------------------------------------------------------

    /** Sets the failure mode that will be applied to write operations. */
    public void setFailureMode(FailureMode mode) {
        this.failureMode = mode;
    }

    public FailureMode getFailureMode() {
        return failureMode;
    }

    private void checkWriteFailure() {
        switch (failureMode) {
            case TIMEOUT:
                throw new RuntimeException("MockStorageNodeAdapter: simulated timeout");
            case CRASH:
                throw new RuntimeException("MockStorageNodeAdapter: simulated node crash");
            case DISK_FULL:
                throw new RuntimeException("MockStorageNodeAdapter: simulated disk full");
            default:
                // NONE — proceed normally
        }
    }

    // -------------------------------------------------------------------------
    // WAL operations
    // -------------------------------------------------------------------------

    @Override
    public void appendWAL(WALEntry entry) {
        checkWriteFailure();
        wal.add(entry);
    }

    @Override
    public WALEntry readWAL(long lsn) {
        int index = (int) lsn - 1;
        if (index < 0 || index >= wal.size()) {
            return null;
        }
        return wal.get(index);
    }

    /** Returns the current latest LSN (0 if WAL is empty). */
    public long getLatestLSN() {
        return wal.size();
    }

    // -------------------------------------------------------------------------
    // B-Tree operations
    // -------------------------------------------------------------------------

    @Override
    public void putItem(String partitionKey, String sortKey, Map<String, AttributeValue> item) {
        checkWriteFailure();
        String sk = sortKey != null ? sortKey : "";
        btree.computeIfAbsent(partitionKey, k -> new TreeMap<>())
             .put(sk, new HashMap<>(item));
    }

    @Override
    public ItemResult getItem(String partitionKey, String sortKey) {
        String sk = sortKey != null ? sortKey : "";
        TreeMap<String, Map<String, AttributeValue>> inner = btree.get(partitionKey);
        if (inner == null) {
            return null;
        }
        Map<String, AttributeValue> attributes = inner.get(sk);
        if (attributes == null) {
            return null;
        }
        return new ItemResult(partitionKey, sortKey, attributes);
    }

    @Override
    public void deleteItem(String partitionKey, String sortKey) {
        checkWriteFailure();
        String sk = sortKey != null ? sortKey : "";
        TreeMap<String, Map<String, AttributeValue>> inner = btree.get(partitionKey);
        if (inner != null) {
            inner.remove(sk);
            if (inner.isEmpty()) {
                btree.remove(partitionKey);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Range scan
    // -------------------------------------------------------------------------

    @Override
    public List<ItemResult> rangeScan(String partitionKey, SortKeyRange range) {
        TreeMap<String, Map<String, AttributeValue>> inner = btree.get(partitionKey);
        if (inner == null) {
            return Collections.emptyList();
        }

        NavigableMap<String, Map<String, AttributeValue>> subMap;
        if (range.getEndKey() == null) {
            subMap = inner.tailMap(range.getStartKey(), true);
        } else {
            subMap = inner.subMap(range.getStartKey(), true, range.getEndKey(), true);
        }

        List<ItemResult> results = new ArrayList<>(subMap.size());
        for (Map.Entry<String, Map<String, AttributeValue>> entry : subMap.entrySet()) {
            String sk = entry.getKey().isEmpty() ? null : entry.getKey();
            results.add(new ItemResult(partitionKey, sk, entry.getValue()));
        }
        return results;
    }

    // -------------------------------------------------------------------------
    // Status and checkpoint
    // -------------------------------------------------------------------------

    @Override
    public StorageNodeStatus getStatus() {
        NodeHealth health = (failureMode == FailureMode.CRASH)
                ? NodeHealth.UNHEALTHY
                : NodeHealth.HEALTHY;

        long walSizeBytes = (long) wal.size() * 256; // rough estimate per entry
        long diskUsageBytes = walSizeBytes + (long) btree.size() * 1024;
        long uptimeMs = System.currentTimeMillis() - startTimeMs;

        return new StorageNodeStatus(
                nodeId,
                availabilityZone,
                health,
                diskUsageBytes,
                walSizeBytes,
                checkpointLSN,
                uptimeMs
        );
    }

    @Override
    public void checkpoint() {
        checkpointLSN = getLatestLSN();
    }

    // -------------------------------------------------------------------------
    // Crash recovery
    // -------------------------------------------------------------------------

    /**
     * Simulates crash recovery: clears the B-Tree and replays all WAL entries
     * to rebuild state from scratch. This mirrors what a real StorageNode C++
     * would do on restart (Requirement 6.4).
     */
    public void recoverFromWAL() {
        btree.clear();
        for (WALEntry entry : wal) {
            replayEntry(entry);
        }
    }

    private void replayEntry(WALEntry entry) {
        String sk = entry.getSortKey() != null ? entry.getSortKey() : "";
        switch (entry.getOperationType()) {
            case PUT_ITEM:
            case UPDATE_ITEM:
                btree.computeIfAbsent(entry.getPartitionKey(), k -> new TreeMap<>())
                     .put(sk, new HashMap<>(entry.getItem()));
                break;
            case DELETE_ITEM:
                TreeMap<String, Map<String, AttributeValue>> inner = btree.get(entry.getPartitionKey());
                if (inner != null) {
                    inner.remove(sk);
                    if (inner.isEmpty()) {
                        btree.remove(entry.getPartitionKey());
                    }
                }
                break;
            default:
                // unknown operation type — skip
        }
    }
}
