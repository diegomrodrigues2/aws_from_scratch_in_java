package com.mycloud.ratelimit;

/**
 * Rate limit quotas for a specific account tier.
 *
 * <p>Each field represents the maximum number of requests allowed per evaluation window
 * at the corresponding hierarchy level.
 *
 * @param globalLimit  maximum requests across the entire system (all accounts combined)
 * @param accountLimit maximum requests per individual account
 * @param userLimit    maximum requests per individual user within an account
 * @param serviceLimit maximum requests per individual service within an account
 */
public record TierConfig(int globalLimit, int accountLimit, int userLimit, int serviceLimit) {
}
