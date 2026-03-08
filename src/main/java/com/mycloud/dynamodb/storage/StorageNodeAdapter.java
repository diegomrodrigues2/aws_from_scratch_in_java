package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import com.mycloud.dynamodb.model.WALEntry;

import java.util.List;
import java.util.Map;

/**
 * Adapter/Facade interface that translates Control Plane operations into
 * calls to the C++ StorageNode (WAL + B-Tree).
 *
 * <p>Implementations include {@code GrpcStorageNodeAdapter} for production
 * (gRPC transport) and {@code MockStorageNodeAdapter} for tests.
 *
 * <p>Satisfies Requirements 6.6 and 4.8.
 */
public interface StorageNodeAdapter {

    /** Appends a WAL entry to the node's write-ahead log. */
    void appendWAL(WALEntry entry);

    /** Reads the WAL entry identified by the given log sequence number. */
    WALEntry readWAL(long lsn);

    /** Stores or replaces an item in the B-Tree under the given keys. */
    void putItem(String partitionKey, String sortKey, Map<String, AttributeValue> item);

    /**
     * Retrieves an item by its primary key.
     *
     * @return the item result, or {@code null} if the item does not exist
     */
    ItemResult getItem(String partitionKey, String sortKey);

    /** Removes an item from the B-Tree; no-op if the item does not exist. */
    void deleteItem(String partitionKey, String sortKey);

    /**
     * Returns all items whose sort key falls within {@code range} for the
     * given partition key, ordered by sort key ascending.
     */
    List<ItemResult> rangeScan(String partitionKey, SortKeyRange range);

    /** Returns the current health and resource metrics of this storage node. */
    StorageNodeStatus getStatus();

    /**
     * Triggers a checkpoint: flushes the B-Tree to disk and records the
     * latest committed LSN so that WAL prefix can be safely truncated.
     */
    void checkpoint();
}
