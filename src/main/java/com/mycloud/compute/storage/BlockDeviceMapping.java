package com.mycloud.compute.storage;

/**
 * Mapping between a logical block device and a volume or snapshot.
 * {@code volumeId} and {@code snapshotId} are nullable (new empty volume if both absent).
 */
public record BlockDeviceMapping(
        String deviceName,
        String volumeId,
        String snapshotId,
        long sizeGB,
        String volumeType,
        boolean deleteOnTermination
) {}
