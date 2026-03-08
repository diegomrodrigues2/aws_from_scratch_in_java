package com.mycloud.compute.api;

/**
 * Command (GoF) interface for ComputeAPI operations.
 * Each operation is encapsulated as an object, enabling logging, auditing and undo.
 * Requirements: 11.2, 14.5
 *
 * @param <R> the result type returned by this command
 */
public interface ComputeCommand<R> {

    /** Identifier of the action (e.g. "RunInstances", "StopInstances"). */
    String actionName();

    /** Executes the command and returns the typed result. */
    R execute();

    /** Audit context: principal, timestamp, parameters. */
    CommandContext getContext();
}
