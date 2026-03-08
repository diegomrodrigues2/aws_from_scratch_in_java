package com.mycloud.dynamodb.metadata;

/**
 * Observer interface for partition map changes (GoF Observer pattern).
 * Implemented by RequestRouter and other components that cache partition metadata.
 *
 * Requirements: 3.4
 */
public interface PartitionMapObserver {

    /**
     * Called when the partition map for a table has changed.
     * Implementations should invalidate their local cache for the affected table.
     *
     * @param event details of the change including tableId, partitionId, and new version
     */
    void onPartitionMapChanged(PartitionMapChangeEvent event);
}
