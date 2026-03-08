package com.mycloud.compute.placement;

/**
 * Logical grouping that influences instance placement strategy.
 */
public record PlacementGroup(
        String groupId,
        String groupName,
        PlacementGroupType type
) {}
