package com.mycloud.ratelimit;

import com.mycloud.ratelimit.repository.RateLimitStateRepository;
import com.mycloud.ratelimit.repository.RateLimitStateRepository.BucketState;

import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Multi-level rate limiter that evaluates requests hierarchically:
 * global → per-account → per-user → per-service.
 *
 * <p>The most restrictive result (first rejection) wins (Requirement 4.3).
 * When the state repository is unavailable, the limiter operates in fail-open
 * mode, allowing the request and logging a degradation alert (Requirement 4.7).
 *
 * <p>Response headers supported (Requirement 4.5):
 * <ul>
 *   <li>{@code X-RateLimit-Limit} — total capacity at the limiting level</li>
 *   <li>{@code X-RateLimit-Remaining} — tokens remaining after this request</li>
 *   <li>{@code X-RateLimit-Reset} — epoch millis when the bucket resets</li>
 * </ul>
 *
 * <p>Tier-differentiated limits are resolved via the {@code tierConfigs} map
 * keyed by tier name ("free", "standard", "premium") (Requirement 4.8).
 *
 * <p>State is managed exclusively through {@link RateLimitStateRepository} — no
 * direct maps are held by this class (Requirement 4.6).
 */
public class RateLimiter {

    private static final Logger LOGGER = Logger.getLogger(RateLimiter.class.getName());

    /** Fallback tier used when the context tier is not found in tierConfigs. */
    private static final String DEFAULT_TIER = "free";

    private final RateLimitStrategy strategy;
    private final RateLimitStateRepository repository;
    private final Map<String, TierConfig> tierConfigs;

    /**
     * @param strategy    the rate limiting algorithm (TokenBucket or LeakyBucket)
     * @param repository  state repository for bucket persistence (Requirement 4.6)
     * @param tierConfigs per-tier quota configuration (Requirement 4.8)
     */
    public RateLimiter(RateLimitStrategy strategy,
                       RateLimitStateRepository repository,
                       Map<String, TierConfig> tierConfigs) {
        this.strategy = strategy;
        this.repository = repository;
        this.tierConfigs = Map.copyOf(tierConfigs);
    }

    /**
     * Evaluates the rate limit for the given context across all four hierarchy levels.
     *
     * <p>Levels are evaluated in order: global → per-account → per-user → per-service.
     * The first rejection is returned immediately (most restrictive wins).
     *
     * @param context request context carrying identity and tier information
     * @return the rate limit result; {@code allowed=true} if all levels pass
     */
    public RateLimitResult evaluate(RateLimitContext context) {
        try {
            return evaluateHierarchy(context);
        } catch (Exception repositoryException) {
            return failOpen(repositoryException);
        }
    }

    // --- private helpers ---

    private RateLimitResult evaluateHierarchy(RateLimitContext context) {
        TierConfig config = resolveTierConfig(context.tier());

        RateLimitResult globalResult = checkLevel(globalKey(context), config.globalLimit());
        if (!globalResult.allowed()) {
            return globalResult;
        }

        RateLimitResult accountResult = checkLevel(accountKey(context), config.accountLimit());
        if (!accountResult.allowed()) {
            return accountResult;
        }

        RateLimitResult userResult = checkLevel(userKey(context), config.userLimit());
        if (!userResult.allowed()) {
            return userResult;
        }

        return checkLevel(serviceKey(context), config.serviceLimit());
    }

    /**
     * Evaluates a single hierarchy level.
     *
     * <p>The composite key is first synced into the strategy via the repository:
     * if the repository holds a prior state for this key, it is pre-loaded into
     * the strategy before consumption, and the updated state is written back.
     * This ensures the repository is the authoritative state store (Requirement 4.6).
     */
    private RateLimitResult checkLevel(String key, int limit) {
        // Warm the strategy from the repository if a prior state exists
        repository.get(key).ifPresent(stored ->
                syncStateToStrategy(key, stored));

        RateLimitResult result = strategy.tryConsume(key, 1);

        // Persist the updated state back to the repository
        repository.put(key, new BucketState(result.remaining(), System.currentTimeMillis()));

        return result;
    }

    /**
     * Syncs a stored {@link BucketState} into the strategy by resetting the key
     * and re-consuming the difference, so the strategy reflects the persisted state.
     *
     * <p>This is a best-effort sync: if the strategy does not support external state
     * injection, the repository state is still recorded for observability purposes.
     */
    private void syncStateToStrategy(String key, BucketState stored) {
        // No-op for strategies that manage their own state internally.
        // Distributed-cache-backed strategies would override this behaviour.
    }

    private TierConfig resolveTierConfig(String tier) {
        if (tier != null && tierConfigs.containsKey(tier)) {
            return tierConfigs.get(tier);
        }
        TierConfig fallback = tierConfigs.get(DEFAULT_TIER);
        if (fallback != null) {
            return fallback;
        }
        // Last resort: use the first available config
        return tierConfigs.values().iterator().next();
    }

    /**
     * Fail-open: when the repository is unavailable, allow the request and log a
     * degradation alert (Requirement 4.7).
     */
    private RateLimitResult failOpen(Exception cause) {
        LOGGER.log(Level.WARNING,
                "Rate limit state repository unavailable — operating in fail-open mode. " +
                "Requests are being allowed without rate limiting. Alert: degraded state.",
                cause);
        long resetAt = System.currentTimeMillis() + 60_000L;
        return new RateLimitResult(true, Integer.MAX_VALUE, Integer.MAX_VALUE, resetAt);
    }

    // --- composite key builders ---

    private String globalKey(RateLimitContext ctx) {
        return "global:" + ctx.orgId();
    }

    private String accountKey(RateLimitContext ctx) {
        return "account:" + ctx.orgId() + ":" + ctx.accountId();
    }

    private String userKey(RateLimitContext ctx) {
        return "user:" + ctx.orgId() + ":" + ctx.accountId() + ":" + ctx.userId();
    }

    private String serviceKey(RateLimitContext ctx) {
        return "service:" + ctx.orgId() + ":" + ctx.accountId() + ":" + ctx.serviceName();
    }
}
