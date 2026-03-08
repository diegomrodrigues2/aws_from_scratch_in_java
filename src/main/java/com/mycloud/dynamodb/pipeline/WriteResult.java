package com.mycloud.dynamodb.pipeline;

import java.util.Objects;

/**
 * Value object representing the outcome of a {@link WritePipeline#execute} call.
 *
 * <p>Use the static factory methods {@link #success(long, int)} and
 * {@link #failure(String)} to construct instances.
 */
public final class WriteResult {

    private final boolean success;
    private final long lsn;
    private final int committedReplicas;
    private final String errorMessage;

    private WriteResult(boolean success, long lsn, int committedReplicas, String errorMessage) {
        this.success = success;
        this.lsn = lsn;
        this.committedReplicas = committedReplicas;
        this.errorMessage = errorMessage;
    }

    /** Creates a successful result with the committed LSN and replica count. */
    public static WriteResult success(long lsn, int committedReplicas) {
        return new WriteResult(true, lsn, committedReplicas, null);
    }

    /** Creates a failure result with a descriptive error message. */
    public static WriteResult failure(String errorMessage) {
        return new WriteResult(false, -1L, 0, Objects.requireNonNull(errorMessage));
    }

    public boolean isSuccess() { return success; }
    public long getLsn() { return lsn; }
    public int getCommittedReplicas() { return committedReplicas; }
    public String getErrorMessage() { return errorMessage; }

    @Override
    public String toString() {
        return success
                ? "WriteResult{success, lsn=" + lsn + ", committedReplicas=" + committedReplicas + "}"
                : "WriteResult{failure, error='" + errorMessage + "'}";
    }
}
