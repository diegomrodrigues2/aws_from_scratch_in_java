package com.mycloud.compute.admission;

import java.util.List;
import java.util.Objects;

/**
 * Result returned by {@link AdmissionService#admit} on success.
 * Contains the persisted {@link LaunchRequest} and the pre-allocated instance IDs.
 *
 * <p>Requirements: 1.4, 1.6
 */
public record AdmissionResult(
        LaunchRequest launchRequest,
        List<String> instanceIds,
        boolean fromCache
) {
    public AdmissionResult {
        Objects.requireNonNull(launchRequest, "launchRequest must not be null");
        Objects.requireNonNull(instanceIds, "instanceIds must not be null");
        instanceIds = List.copyOf(instanceIds);
    }
}
