package com.mycloud.dynamodb.transaction;

import java.util.Objects;

/**
 * Metadata for an in-flight transaction, persisted for coordinator recovery.
 * Requirements: 15.9
 */
public class TransactionMetadata {

    private final String transactionId;
    private final long startTimestamp;
    private final String status;

    public TransactionMetadata(String transactionId, long startTimestamp, String status) {
        this.transactionId = Objects.requireNonNull(transactionId, "transactionId must not be null");
        this.startTimestamp = startTimestamp;
        this.status = Objects.requireNonNull(status, "status must not be null");
    }

    public String getTransactionId() { return transactionId; }
    public long getStartTimestamp() { return startTimestamp; }
    public String getStatus() { return status; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TransactionMetadata)) return false;
        TransactionMetadata that = (TransactionMetadata) o;
        return startTimestamp == that.startTimestamp
                && Objects.equals(transactionId, that.transactionId)
                && Objects.equals(status, that.status);
    }

    @Override
    public int hashCode() {
        return Objects.hash(transactionId, startTimestamp, status);
    }
}
