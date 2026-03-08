package com.mycloud.dynamodb.consensus;

/**
 * Observer interface for leader change notifications (GoF Observer pattern).
 *
 * <p>Implementations include MetadataService (to update the PartitionMap),
 * RequestRouters (to invalidate their local caches), and AutoAdmin (to trigger
 * healing when a partition becomes unavailable).
 *
 * Requirements: 7.7, 7.8, 7.9
 */
public interface LeaderChangeObserver {

    /**
     * Called when leadership changes within a ReplicationGroup.
     *
     * @param event the event describing the leadership change
     */
    void onLeaderChanged(LeaderChangeEvent event);
}
