package com.mycloud.discovery;

/**
 * Observer notified when the service topology changes (Observer Pattern).
 *
 * <p>Requirements: 5.11, 14.5
 */
public interface TopologyObserver {

    /**
     * Called whenever a topology change event occurs in the {@link ServiceRegistry}.
     *
     * @param event the topology change event
     */
    void onTopologyChange(TopologyEvent event);
}
