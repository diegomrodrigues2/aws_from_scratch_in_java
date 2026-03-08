package com.mycloud.compute.placement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Spread placement strategy: distributes instances across the maximum number of
 * distinct hosts and failure domains to maximise fault tolerance.
 *
 * <p>Scoring heuristic: prefer hosts with the <em>most</em> available vCPUs
 * (i.e. least utilised), so that each new instance lands on a different host
 * as long as capacity allows.
 *
 * Requirements: 3.3, 3.5, 14.2
 */
public final class SpreadStrategy implements PlacementStrategy {

    @Override
    public String name() {
        return "spread";
    }

    /**
     * Orders candidates by descending available vCPUs (most free capacity first).
     * Ties are broken by descending available memory, then by hostId for determinism.
     */
    @Override
    public List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints) {
        List<HostCandidate> sorted = new ArrayList<>(candidates);
        sorted.sort(
            Comparator.comparingInt(HostCandidate::availableVCPUs).reversed()
                .thenComparing(Comparator.comparingLong(HostCandidate::availableMemoryMB).reversed())
                .thenComparing(HostCandidate::hostId)
        );
        return sorted;
    }
}
