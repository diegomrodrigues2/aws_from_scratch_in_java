package com.mycloud.compute.placement;

/**
 * Constraints used to filter and score host candidates during placement.
 * Nullable fields represent optional (soft) constraints.
 */
public record PlacementConstraints(
        String requiredAZ,
        String placementGroupId,
        int requiredVCPUs,
        long requiredMemoryMB,
        String hardwareProfile,
        String tenancy
) {}
