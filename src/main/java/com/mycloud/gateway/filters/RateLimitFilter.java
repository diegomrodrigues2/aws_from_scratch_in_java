package com.mycloud.gateway.filters;

import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.ratelimit.RateLimitContext;
import com.mycloud.ratelimit.RateLimitResult;
import com.mycloud.ratelimit.RateLimiter;
import com.mycloud.security.auth.JWTPayload;

import java.util.Objects;

/**
 * Enforces multi-level rate limiting for authenticated requests.
 *
 * <p>Expects {@link AuthenticationFilter#ATTR_JWT_PAYLOAD} to be set on the request.
 * Populates the standard rate-limit response headers on every request (allowed or not).
 *
 * <p>On rejection the filter writes HTTP 429 and does NOT call the chain.
 *
 * <p>Requirements: 8.7, 4.3, 4.4, 4.5
 */
public final class RateLimitFilter implements GatewayFilter {

    static final int ORDER = 30;

    private final RateLimiter rateLimiter;
    /** Default service name used when the path cannot be resolved to a service. */
    private final String defaultServiceName;

    public RateLimitFilter(RateLimiter rateLimiter, String defaultServiceName) {
        this.rateLimiter = Objects.requireNonNull(rateLimiter, "rateLimiter must not be null");
        this.defaultServiceName = Objects.requireNonNull(defaultServiceName, "defaultServiceName must not be null");
    }

    @Override
    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
            throws GatewayException {
        JWTPayload payload = (JWTPayload) request.getAttribute(AuthenticationFilter.ATTR_JWT_PAYLOAD);

        String orgId = payload != null ? payload.getOrgId() : "unknown";
        String accountId = payload != null ? payload.getAccountId() : "unknown";
        String userId = payload != null ? payload.getSub() : "anonymous";
        String tier = resolveTier(request);
        String serviceName = resolveServiceName(request.getPath());

        RateLimitContext context = new RateLimitContext(orgId, accountId, userId, serviceName, tier);
        RateLimitResult result = rateLimiter.evaluate(context);

        // Always set rate-limit headers (req 4.5)
        response.setHeader("X-RateLimit-Limit", String.valueOf(result.limit()));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(result.remaining()));
        response.setHeader("X-RateLimit-Reset", String.valueOf(result.resetAt()));

        if (!result.allowed()) {
            response.setStatusCode(429);
            response.setBody("Too Many Requests");
            return;
        }

        chain.doFilter(request, response);
    }

    @Override
    public int getOrder() { return ORDER; }

    // ── private helpers ───────────────────────────────────────────────────────

    private String resolveTier(GatewayRequest request) {
        String tier = request.getHeader("X-Account-Tier");
        return (tier != null && !tier.isBlank()) ? tier : "free";
    }

    private String resolveServiceName(String path) {
        // Extract the first path segment as the logical service name.
        // e.g. "/v1/storage/objects" → "storage"
        if (path == null || path.isEmpty()) return defaultServiceName;
        String[] segments = path.replaceAll("^/+", "").split("/");
        for (String segment : segments) {
            if (!segment.isEmpty() && !segment.matches("v\\d+")) {
                return segment;
            }
        }
        return defaultServiceName;
    }
}
