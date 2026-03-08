package com.mycloud.compute.metering;

import java.util.Map;

/**
 * Immutable record of resource consumption for billing and auditing.
 * Stored append-only; never mutated after creation.
 */
public record UsageRecord(
        String recordId,
        String instanceId,
        UsageType resourceType,
        String accountId,
        long startTimestamp,
        long endTimestamp,
        long quantity,
        String unit,
        Map<String, String> metadata
) {}
