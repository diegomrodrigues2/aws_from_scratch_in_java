package com.mycloud.vpc.control;

import com.mycloud.vpc.intent.RouteEntry;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Compiled route table for efficient Longest Prefix Match (LPM) lookups.
 * Routes are sorted by prefix length descending (most specific first).
 * Selection is deterministic: same destination + same routes = same RouteEntry.
 *
 * <p>Requirements: 4.2, 4.11
 */
public record CompiledRouteTable(List<RouteEntry> sortedRoutes) {

    /**
     * Creates a CompiledRouteTable from an unsorted list of routes.
     * Sorts routes by prefix length descending for LPM efficiency.
     */
    public static CompiledRouteTable from(List<RouteEntry> routes) {
        List<RouteEntry> sorted = routes.stream()
            .sorted(Comparator.comparingInt(
                (RouteEntry r) -> r.destinationCidr().prefixLength()).reversed())
            .toList();
        return new CompiledRouteTable(sorted);
    }

    /**
     * Selects the most specific route (longest prefix match) for the given destination IP.
     * Deterministic: same destination + same routes always yields the same RouteEntry.
     *
     * @param destinationIp the destination IP address as a 32-bit int
     * @return the matching RouteEntry, or empty if no route matches
     */
    public Optional<RouteEntry> longestPrefixMatch(int destinationIp) {
        return sortedRoutes.stream()
            .filter(r -> r.destinationCidr().containsIp(destinationIp))
            .findFirst();
    }
}
