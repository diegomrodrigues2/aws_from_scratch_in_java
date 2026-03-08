package com.mycloud.compute.storage;

/**
 * Immutable boot template (AMI) containing OS, configuration and initial data.
 */
public record Image(
        String imageId,
        String name,
        String description,
        String architecture,
        long sizeGB,
        String ownerId,
        long createdAt
) {}
