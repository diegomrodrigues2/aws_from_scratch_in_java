package com.mycloud.ratelimit;

/**
 * Result of a rate limit check.
 *
 * @param allowed   whether the request is allowed
 * @param limit     the total token capacity for this key
 * @param remaining tokens remaining after this request
 * @param resetAt   epoch millis when the bucket will be fully replenished
 */
public record RateLimitResult(boolean allowed, int limit, int remaining, long resetAt) {
}
