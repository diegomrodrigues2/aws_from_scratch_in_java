package com.mycloud.compute.placement;

import java.util.List;

/**
 * Strategy (GoF) for scoring host candidates during placement.
 * Implementations define how candidates are ranked after the filtering phase.
 * Requirements: 3.3, 3.4, 3.5, 14.2
 */
public interface PlacementStrategy {

    /** Unique name of this strategy (e.g. "spread", "bin-pack"). */
    String name();

    /**
     * Ranks the already-filtered host candidates from most to least preferred.
     *
     * @param candidates hosts that passed all hard-constraint filters
     * @param constraints placement constraints (PlacementGroup, AZ, etc.)
     * @return a new list ordered by descending preference (index 0 = best)
     */
    List<HostCandidate> score(List<HostCandidate> candidates, PlacementConstraints constraints);
}
