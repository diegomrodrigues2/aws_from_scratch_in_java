package com.mycloud.compute.instance;

import com.mycloud.compute.lifecycle.InstanceState;

import java.util.Map;

/**
 * Read-only projection of the consolidated instance state.
 * Returned by {@link InstanceAggregate#toSummary()}.
 * Requirement 10.6
 */
public record InstanceSummary(
        String instanceId,
        String accountId,
        String region,
        String availabilityZone,
        InstanceState state,
        String instanceTypeId,
        int vCPUs,
        long memoryMB,
        String privateIpAddress,
        String publicIpAddress,
        Map<String, String> tags,
        long createdAt
) {}
