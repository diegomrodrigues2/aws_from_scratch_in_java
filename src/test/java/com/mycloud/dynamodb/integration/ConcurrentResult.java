package com.mycloud.dynamodb.integration;

import java.util.Collections;
import java.util.List;

/**
 * Result of a concurrent test execution.
 * 
 * @param successCount number of successful task executions
 * @param failureCount number of failed task executions
 * @param exceptions list of exceptions thrown during execution
 * 
 * <p>Requirements: 1.7, NF-1.3
 */
public record ConcurrentResult(
    int successCount,
    int failureCount,
    List<Throwable> exceptions
) {
    public ConcurrentResult {
        if (successCount < 0) {
            throw new IllegalArgumentException("successCount must be non-negative");
        }
        if (failureCount < 0) {
            throw new IllegalArgumentException("failureCount must be non-negative");
        }
        exceptions = Collections.unmodifiableList(exceptions);
    }
    
    /**
     * Returns the total number of task executions.
     */
    public int totalExecutions() {
        return successCount + failureCount;
    }
    
    /**
     * Returns true if all executions succeeded.
     */
    public boolean allSucceeded() {
        return failureCount == 0 && exceptions.isEmpty();
    }
    
    /**
     * Returns a summary string of the result.
     */
    public String summary() {
        return String.format("Success: %d, Failures: %d, Exceptions: %d",
            successCount, failureCount, exceptions.size());
    }
}
