package com.mycloud.compute.api;

import com.mycloud.compute.lifecycle.InstanceState;

/**
 * Health status and event summary for a single instance.
 * Returned by {@link DescribeInstanceStatusCommand}.
 * Requirements: 11.8
 */
public record InstanceStatus(
        String instanceId,
        InstanceState state,
        String health,
        long appliedVersion,
        String error,
        boolean errorIsTransient,
        long lastReportedAt
) {}
