package com.mycloud.gateway.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Ordered chain of {@link GatewayFilter}s (Chain of Responsibility pattern).
 *
 * <p>Filters are sorted by {@link GatewayFilter#getOrder()} at construction time.
 * Each call to {@link #doFilter} advances the internal cursor by one position,
 * invoking the next filter in the chain. When all filters have been executed the
 * chain is exhausted and processing stops.
 *
 * <p>A new {@link FilterChain} instance must be created per request so that the
 * cursor is always reset to zero.
 *
 * <p>Requirement 14.6 — Chain of Responsibility pattern.
 */
public final class FilterChain {

    private final List<GatewayFilter> filters;
    private int currentIndex;

    /**
     * Creates a chain from the given filters, sorted by {@link GatewayFilter#getOrder()}.
     *
     * @param filters the filters to include; must not be null
     */
    public FilterChain(List<GatewayFilter> filters) {
        Objects.requireNonNull(filters, "filters must not be null");
        List<GatewayFilter> sorted = new ArrayList<>(filters);
        sorted.sort(Comparator.comparingInt(GatewayFilter::getOrder));
        this.filters = List.copyOf(sorted);
        this.currentIndex = 0;
    }

    /**
     * Invokes the next filter in the chain, or does nothing if the chain is exhausted.
     *
     * @param request  the inbound gateway request
     * @param response the mutable response object
     * @throws GatewayException if the next filter throws
     */
    public void doFilter(GatewayRequest request, GatewayResponse response)
            throws GatewayException {
        if (currentIndex < filters.size()) {
            GatewayFilter filter = filters.get(currentIndex++);
            filter.doFilter(request, response, this);
        }
    }

    /** Returns an unmodifiable view of the ordered filter list. */
    public List<GatewayFilter> getFilters() {
        return filters;
    }
}
