package com.mycloud.compute.placement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Bin-packing placement strategy: concentrates instances on the most-utilised
 * hosts to minimise resource fragmentation across the fleet.
 *
 * <p>Scoring heuristic: prefer hosts with the <em>fewest</em> available vCPUs
 * (i.e. most utilised), so that partially-filled hosts are topped up before
 * new hosts are used.
 *
 * Requirements: 3.4, 3.5, 14.2
 */
public final class BinPackStrategy implements PlacementStrategy {

    @Override
    public String name() {
        return "bin-pack";
    }

    /**
     * Orders candidates by ascending available vCPUs (least free capacity first).
     * Ties are broken by ascending available memory, then by hostId for determinism.
     */
    @Override
    public List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints) {
        List<HostCandidate> sorted = new ArrayList<>(candidates);
        sorted.sort(
            Comparator.comparingInt(HostCandidate::availableVCPUs)
                .thenComparingLong(HostCandidate::availableMemoryMB)
                .thenComparing(HostCandidate::hostId)
        );
        return sorted;
    }
}
