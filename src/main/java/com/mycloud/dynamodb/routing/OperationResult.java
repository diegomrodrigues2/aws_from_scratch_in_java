package com.mycloud.dynamodb.routing;

/**
 * Value object representing the outcome of a routed DynamoDB operation.
 *
 * <p>Use the static factories {@link #success(Object)} and {@link #failure(String)}
 * to construct instances.
 *
 * Requirements: 2.1
 */
public final class OperationResult {

    private final boolean success;
    private final Object result;       // nullable on failure
    private final String errorMessage; // nullable on success

    private OperationResult(boolean success, Object result, String errorMessage) {
        this.success = success;
        this.result = result;
        this.errorMessage = errorMessage;
    }

    /** Creates a successful result carrying an optional payload. */
    public static OperationResult success(Object result) {
        return new OperationResult(true, result, null);
    }

    /** Creates a failure result with a human-readable error message. */
    public static OperationResult failure(String errorMessage) {
        return new OperationResult(false, null, errorMessage);
    }

    public boolean isSuccess() { return success; }

    /** Returns the operation payload, or {@code null} for failure results. */
    public Object getResult() { return result; }

    /** Returns the error message, or {@code null} for success results. */
    public String getErrorMessage() { return errorMessage; }

    @Override
    public String toString() {
        return success
                ? "OperationResult{success, result=" + result + "}"
                : "OperationResult{failure, error=" + errorMessage + "}";
    }
}
