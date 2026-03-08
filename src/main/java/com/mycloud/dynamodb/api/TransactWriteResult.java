package com.mycloud.dynamodb.api;

public class TransactWriteResult {

    private final boolean successful;

    public TransactWriteResult(boolean successful) {
        this.successful = successful;
    }

    public boolean isSuccessful() { return successful; }
}
