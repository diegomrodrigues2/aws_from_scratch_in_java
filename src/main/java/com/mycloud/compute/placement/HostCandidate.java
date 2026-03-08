package com.mycloud.compute.placement;

import java.util.Map;

/**
 * Represents a physical host candidate for instance placement,
 * including its current available capacity and metadata.
 */
public record HostCandidate(
        String hostId,
        String availabilityZone,
        int availableVCPUs,
        long availableMemoryMB,
        int totalVCPUs,
        long totalMemoryMB,
        Map<String, String> metadata
) {}
