package com.mycloud.ratelimit;

/**
 * Contextual information for a rate limit evaluation request.
 *
 * @param orgId       organization identifier
 * @param accountId   account identifier (used for per-account limits and tier lookup)
 * @param userId      user identifier (used for per-user limits)
 * @param serviceName target service name (used for per-service limits)
 * @param tier        account tier — "free", "standard", or "premium" (drives TierConfig selection)
 */
public record RateLimitContext(
        String orgId,
        String accountId,
        String userId,
        String serviceName,
        String tier) {
}
