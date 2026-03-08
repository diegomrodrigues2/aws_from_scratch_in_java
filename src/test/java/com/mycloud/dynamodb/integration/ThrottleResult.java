package com.mycloud.dynamodb.integration;

import java.time.Duration;

/**
 * Result of a throttle test execution.
 * 
 * @param successCount number of successful write operations
 * @param throttledCount number of requests that received ProvisionedThroughputExceededException
 * @param elapsed actual elapsed time of the test
 * 
 * <p>Requirements: 1.7, NF-1.3
 */
public record ThrottleResult(
    int successCount,
    int throttledCount,
    Duration elapsed
) {
    public ThrottleResult {
        if (successCount < 0) {
            throw new IllegalArgumentException("successCount must be non-negative");
        }
        if (throttledCount < 0) {
            throw new IllegalArgumentException("throttledCount must be non-negative");
        }
        if (elapsed.isNegative()) {
            throw new IllegalArgumentException("elapsed must be non-negative");
        }
    }
    
    /**
     * Returns the total number of requests submitted.
     */
    public int totalRequests() {
        return successCount + throttledCount;
    }
    
    /**
     * Returns the throttle rate as a percentage (0.0 to 100.0).
     */
    public double throttleRate() {
        int total = totalRequests();
        return total == 0 ? 0.0 : (throttledCount * 100.0) / total;
    }
}
