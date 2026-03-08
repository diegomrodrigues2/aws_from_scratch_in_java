package com.mycloud.gateway.routing;

import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Single entry-point for all external requests (Requirement 8.1).
 *
 * <p>On each call to {@link #handle}:
 * <ol>
 *   <li>The {@link RouteTable} is consulted to find a matching
 *       {@link RouteConfig} for the request path + method.</li>
 *   <li>If no route matches, a 404 response is returned immediately.</li>
 *   <li>The resolved {@link RouteConfig} is stored as the request attribute
 *       {@value #ATTR_ROUTE_CONFIG} so downstream filters (e.g.
 *       {@code RoutingFilter}) can use it without re-resolving.</li>
 *   <li>A fresh {@link FilterChain} is created from the registered filters
 *       and executed.</li>
 *   <li>Any {@link GatewayException} thrown by the chain is translated into
 *       the corresponding HTTP error response.</li>
 * </ol>
 *
 * <p>Requirements: 8.1, 8.2, 8.9, 14.6
 */
public final class APIGateway {

    /** Request attribute key under which the resolved {@link RouteConfig} is stored. */
    public static final String ATTR_ROUTE_CONFIG = "gateway.routeConfig";

    private final List<GatewayFilter> filters;
    private final RouteTable routeTable;

    /**
     * @param filters    ordered list of filters that form the processing pipeline
     * @param routeTable the route registry used to resolve incoming requests
     */
    public APIGateway(List<GatewayFilter> filters, RouteTable routeTable) {
        Objects.requireNonNull(filters, "filters must not be null");
        Objects.requireNonNull(routeTable, "routeTable must not be null");
        this.filters = List.copyOf(filters);
        this.routeTable = routeTable;
    }

    /**
     * Processes an inbound request through the filter pipeline.
     *
     * @param request the inbound gateway request
     * @return the response produced by the pipeline (never null)
     */
    public GatewayResponse handle(GatewayRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        GatewayResponse response = new GatewayResponse();

        Optional<RouteConfig> routeOpt = routeTable.resolve(request.getPath(), request.getMethod());
        if (routeOpt.isEmpty()) {
            response.setStatusCode(404);
            response.setBody("Not Found: no route for " + request.getMethod() + " " + request.getPath());
            return response;
        }

        request.setAttribute(ATTR_ROUTE_CONFIG, routeOpt.get());

        FilterChain chain = new FilterChain(filters);
        try {
            chain.doFilter(request, response);
        } catch (GatewayException e) {
            response.setStatusCode(e.getStatusCode());
            response.setBody(e.getMessage());
        }

        return response;
    }
}
