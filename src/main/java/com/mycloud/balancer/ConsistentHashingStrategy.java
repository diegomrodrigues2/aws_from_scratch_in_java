package com.mycloud.balancer;

import com.mycloud.discovery.ServiceInstance;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Consistent hashing load balancing strategy.
 *
 * <p>Places each instance on a virtual hash ring using {@code virtualNodes} virtual nodes per
 * instance (default 150). For a given {@code requestKey}, the ring is queried for the nearest
 * clockwise node, ensuring the same key always maps to the same instance as long as the instance
 * list is unchanged. This minimises redistribution when instances are added or removed.
 *
 * <p>The ring is rebuilt on every {@link #select} call when the instance list differs from the
 * previously cached one (detected by comparing instance IDs). This keeps the implementation
 * simple and correct without requiring external synchronisation.
 *
 * <p>Requirements: 7.4, 14.2
 */
public class ConsistentHashingStrategy implements BalancingStrategy {

    private static final int DEFAULT_VIRTUAL_NODES = 150;

    private final int virtualNodes;

    /** Cached hash ring: hash position → ServiceInstance. */
    private volatile TreeMap<Long, ServiceInstance> ring = new TreeMap<>();

    /** Snapshot of instance IDs used to build the current ring. */
    private volatile List<String> cachedInstanceIds = List.of();

    public ConsistentHashingStrategy() {
        this(DEFAULT_VIRTUAL_NODES);
    }

    public ConsistentHashingStrategy(int virtualNodes) {
        this.virtualNodes = virtualNodes;
    }

    @Override
    public ServiceInstance select(List<ServiceInstance> instances, String requestKey) {
        if (instances == null || instances.isEmpty()) {
            return null;
        }
        if (instances.size() == 1) {
            return instances.get(0);
        }

        rebuildRingIfNeeded(instances);

        String key = requestKey != null ? requestKey : "";
        long hash = hash(key);

        Map.Entry<Long, ServiceInstance> entry = ring.ceilingEntry(hash);
        if (entry == null) {
            // Wrap around to the first node on the ring
            entry = ring.firstEntry();
        }
        return entry.getValue();
    }

    // -------------------------------------------------------------------------
    // Ring management
    // -------------------------------------------------------------------------

    private void rebuildRingIfNeeded(List<ServiceInstance> instances) {
        List<String> currentIds = instances.stream()
                .map(ServiceInstance::instanceId)
                .sorted()
                .toList();

        if (!currentIds.equals(cachedInstanceIds)) {
            ring = buildRing(instances);
            cachedInstanceIds = currentIds;
        }
    }

    private TreeMap<Long, ServiceInstance> buildRing(List<ServiceInstance> instances) {
        TreeMap<Long, ServiceInstance> newRing = new TreeMap<>();
        for (ServiceInstance instance : instances) {
            for (int i = 0; i < virtualNodes; i++) {
                long position = hash(instance.instanceId() + "#" + i);
                newRing.put(position, instance);
            }
        }
        return newRing;
    }

    // -------------------------------------------------------------------------
    // Hashing
    // -------------------------------------------------------------------------

    /**
     * Produces a stable 64-bit hash for the given input using MD5.
     * Uses the first 8 bytes of the MD5 digest interpreted as a big-endian long.
     */
    private static long hash(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            long value = 0;
            for (int i = 0; i < 8; i++) {
                value = (value << 8) | (digest[i] & 0xFFL);
            }
            return value;
        } catch (NoSuchAlgorithmException e) {
            // MD5 is guaranteed to be available in every JVM
            throw new IllegalStateException("MD5 algorithm not available", e);
        }
    }
}
