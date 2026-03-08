package com.mycloud.compute.vmm;

import java.util.HashMap;
import java.util.Map;

/**
 * Configuration for MockVMMProvider failure injection.
 *
 * Allows tests to configure specific operations to fail with either
 * transient (retryable) or terminal errors.
 *
 * Usage:
 * <pre>
 *   MockVMMConfig config = new MockVMMConfig()
 *       .failOn("startVM", true)   // transient failure
 *       .failOn("createVM", false); // terminal failure
 * </pre>
 */
public class MockVMMConfig {

    /** Maps operation name → isTransient flag. */
    private final Map<String, Boolean> failures = new HashMap<>();

    /**
     * Configures the given operation to throw a VMMException.
     *
     * @param operation  operation name (e.g. "startVM", "createVM")
     * @param isTransient true for retryable errors, false for terminal errors
     */
    public MockVMMConfig failOn(String operation, boolean isTransient) {
        failures.put(operation, isTransient);
        return this;
    }

    /** Removes a previously configured failure for the given operation. */
    public MockVMMConfig clearFailure(String operation) {
        failures.remove(operation);
        return this;
    }

    /**
     * Checks if the operation should fail and throws VMMException if configured.
     * Called by MockVMMProvider before executing each operation.
     */
    void checkFailure(String operation) {
        Boolean isTransient = failures.get(operation);
        if (isTransient != null) {
            throw new VMMException(
                "Configured failure for operation: " + operation,
                isTransient
            );
        }
    }
}
