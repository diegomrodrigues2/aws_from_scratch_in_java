package com.mycloud.compute.api;

import com.mycloud.core.identity.Principal;

import java.util.Map;
import java.util.Objects;

/**
 * Immutable audit context carried by every {@link ComputeCommand}.
 * Captures the caller identity, invocation timestamp and operation parameters
 * for logging and auditing purposes.
 * Requirements: 11.2, 14.5
 */
public record CommandContext(
        Principal principal,
        long timestamp,
        Map<String, Object> parameters
) {
    public CommandContext {
        Objects.requireNonNull(principal, "principal must not be null");
        parameters = parameters != null ? Map.copyOf(parameters) : Map.of();
    }

    /** Convenience factory using the current system time. */
    public static CommandContext of(Principal principal, Map<String, Object> parameters) {
        return new CommandContext(principal, System.currentTimeMillis(), parameters);
    }
}
