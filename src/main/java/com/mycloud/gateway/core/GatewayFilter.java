package com.mycloud.gateway.core;

/**
 * Single unit of processing in the API Gateway pipeline (Chain of Responsibility).
 *
 * <p>Implementations must call {@code chain.doFilter(request, response)} to pass
 * control to the next filter, or write a terminal response and return without
 * calling the chain (e.g. when rejecting with 401/403/429).
 *
 * <p>Requirement 14.6 — Chain of Responsibility pattern.
 */
public interface GatewayFilter {

    /**
     * Processes the request/response pair and optionally delegates to the next filter.
     *
     * @param request  the inbound gateway request
     * @param response the mutable response object
     * @param chain    the remaining filter chain
     * @throws GatewayException if an unrecoverable error occurs
     */
    void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
            throws GatewayException;

    /**
     * Execution order — lower values run first.
     * Typical ordering: Auth(10) → Authz(20) → RateLimit(30) → Routing(40).
     */
    int getOrder();
}
