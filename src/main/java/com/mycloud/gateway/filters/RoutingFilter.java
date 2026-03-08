package com.mycloud.gateway.filters;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.balancer.ServiceUnavailableException;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;

import java.util.Objects;

/**
 * Terminal filter that resolves the target service instance via the
 * {@link LoadBalancer} and records the routing decision on the response.
 *
 * <p>On success the selected {@link ServiceInstance} is stored as the request
 * attribute {@value #ATTR_TARGET_INSTANCE} and the response status is set to
 * 200 (the actual upstream call is outside the scope of this filter).
 *
 * <p>When no healthy instance is available the filter writes HTTP 503 and does
 * NOT call the chain.
 *
 * <p>Requirements: 8.2, 8.8, 7.5, 7.6
 */
public final class RoutingFilter implements GatewayFilter {

    /** Request attribute key under which the selected instance is stored. */
    public static final String ATTR_TARGET_INSTANCE = "routing.targetInstance";

    static final int ORDER = 40;

    private final LoadBalancer loadBalancer;

    public RoutingFilter(LoadBalancer loadBalancer) {
        this.loadBalancer = Objects.requireNonNull(loadBalancer, "loadBalancer must not be null");
    }

    @Override
    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
            throws GatewayException {
        String serviceName = resolveServiceName(request.getPath());
        String requestKey = request.getHeader("X-Routing-Key");

        ServiceInstance target;
        try {
            target = loadBalancer.route(serviceName, requestKey);
        } catch (ServiceUnavailableException e) {
            response.setStatusCode(503);
            response.setBody("Service Unavailable: " + e.getMessage());
            return;
        }

        request.setAttribute(ATTR_TARGET_INSTANCE, target);
        // In a real implementation the request would be forwarded to
        // target.host():target.port() here. The filter records the decision
        // and delegates to any remaining chain filters (none in default setup).
        chain.doFilter(request, response);
    }

    @Override
    public int getOrder() { return ORDER; }

    // ── private helpers ───────────────────────────────────────────────────────

    private String resolveServiceName(String path) {
        if (path == null || path.isEmpty()) return "default";
        String[] segments = path.replaceAll("^/+", "").split("/");
        for (String segment : segments) {
            if (!segment.isEmpty() && !segment.matches("v\\d+")) {
                return segment;
            }
        }
        return "default";
    }
}
