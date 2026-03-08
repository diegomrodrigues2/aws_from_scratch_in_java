package com.mycloud.vpc.control;

/**
 * Observer (GoF) for {@link MappingService} changes.
 * Notified when a mapping is registered, updated, or removed.
 *
 * <p>Requirements: 7.6
 */
public interface MappingObserver {

    /**
     * Called when a mapping is registered or updated.
     *
     * @param entry the new or updated mapping entry
     */
    void onMappingChanged(MappingEntry entry);

    /**
     * Called when a mapping is removed.
     *
     * @param vni       the VXLAN Network Identifier of the removed mapping
     * @param privateIp the private IP address of the removed mapping
     */
    void onMappingRemoved(int vni, String privateIp);
}
