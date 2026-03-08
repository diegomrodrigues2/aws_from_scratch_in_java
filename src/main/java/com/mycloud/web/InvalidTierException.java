package com.mycloud.web;

/**
 * Exception for HTTP 400 Bad Request — unknown or unconfigured rate limit tier.
 */
public class InvalidTierException extends WebException {

    public InvalidTierException(String tier) {
        super("InvalidTierException", "Tier '" + tier + "' is not configured");
    }
}
