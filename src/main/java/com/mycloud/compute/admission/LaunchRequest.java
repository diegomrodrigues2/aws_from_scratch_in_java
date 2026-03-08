package com.mycloud.compute.admission;

import com.mycloud.compute.storage.BlockDeviceMapping;

import java.util.List;
import java.util.Map;

/**
 * Immutable record of the intent to create one or more instances.
 * Persisted before any side effects to guarantee idempotency.
 * {@code userData}, {@code placementGroupId}, and {@code availabilityZone} are nullable.
 */
public record LaunchRequest(
        String requestId,
        String accountId,
        String region,
        String clientToken,
        String instanceTypeId,
        String imageId,
        String subnetId,
        List<String> securityGroupIds,
        List<BlockDeviceMapping> blockDeviceMappings,
        String userData,
        int minCount,
        int maxCount,
        String placementGroupId,
        String availabilityZone,
        Map<String, String> tags,
        long createdAt,
        String payloadHash
) {}
