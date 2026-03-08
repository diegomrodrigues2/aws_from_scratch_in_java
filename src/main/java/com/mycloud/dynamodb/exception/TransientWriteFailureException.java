package com.mycloud.dynamodb.exception;

/** Retryable exception thrown when a write fails to reach quorum within the configured timeout. */
public class TransientWriteFailureException extends DynamoDBException {

    public TransientWriteFailureException(String partitionId) {
        super("Write quorum not reached for partition: " + partitionId + " — request is retryable");
    }
}
