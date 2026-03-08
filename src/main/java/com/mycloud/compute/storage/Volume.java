package com.mycloud.compute.storage;

/**
 * Persistent block storage volume with its own lifecycle.
 * {@code attachedInstanceId}, {@code deviceName}, and {@code sourceImageId} are nullable.
 */
public record Volume(
        String volumeId,
        String accountId,
        String availabilityZone,
        long sizeGB,
        String volumeType,
        String attachedInstanceId,
        String deviceName,
        VolumeState state,
        String sourceImageId,
        long createdAt
) {}
