package com.mycloud.vpc.control;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Resolves (VNI, privateIp) → hostId for overlay forwarding.
 * Uses Observer pattern to notify Data Plane edges about mapping changes.
 * O(1) lookup via ConcurrentHashMap.
 *
 * <p>Requirements: 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7
 */
public class MappingService {

    // Key: "vni:privateIp" → MappingEntry
    private final ConcurrentHashMap<String, MappingEntry> mappings = new ConcurrentHashMap<>();

    // CopyOnWriteArrayList ensures safe iteration during concurrent add/remove
    private final List<MappingObserver> observers = new CopyOnWriteArrayList<>();

    /** Registers or updates a mapping. Notifies observers. */
    public void register(int vni, String privateIp, String hostId) {
        MappingEntry entry = new MappingEntry(vni, privateIp, hostId, System.currentTimeMillis());
        mappings.put(key(vni, privateIp), entry);
        notifyChanged(entry);
    }

    /** Removes a mapping. Notifies observers. */
    public void deregister(int vni, String privateIp) {
        mappings.remove(key(vni, privateIp));
        notifyRemoved(vni, privateIp);
    }

    /** Resolves the host location for (vni, privateIp). O(1). */
    public Optional<MappingEntry> resolve(int vni, String privateIp) {
        return Optional.ofNullable(mappings.get(key(vni, privateIp)));
    }

    /** Registers an observer for mapping change notifications. */
    public void addObserver(MappingObserver observer) {
        observers.add(observer);
    }

    /** Removes a previously registered observer. */
    public void removeObserver(MappingObserver observer) {
        observers.remove(observer);
    }

    private void notifyChanged(MappingEntry entry) {
        for (MappingObserver observer : observers) {
            observer.onMappingChanged(entry);
        }
    }

    private void notifyRemoved(int vni, String privateIp) {
        for (MappingObserver observer : observers) {
            observer.onMappingRemoved(vni, privateIp);
        }
    }

    private static String key(int vni, String privateIp) {
        return vni + ":" + privateIp;
    }
}
