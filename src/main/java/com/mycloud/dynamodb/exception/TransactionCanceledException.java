package com.mycloud.dynamodb.exception;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class TransactionCanceledException extends DynamoDBException {

    /** Per-item cancellation reasons, aligned with the order of items in the request. */
    private final List<String> cancellationReasons;

    public TransactionCanceledException(List<String> cancellationReasons) {
        super("Transaction canceled: " + cancellationReasons);
        this.cancellationReasons = Collections.unmodifiableList(
                Objects.requireNonNull(cancellationReasons, "cancellationReasons must not be null"));
    }

    public List<String> getCancellationReasons() {
        return cancellationReasons;
    }
}
