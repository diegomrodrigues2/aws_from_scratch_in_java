package com.mycloud.dynamodb.api;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class TransactWriteRequest {

    private final List<DynamoDBOperation> operations;
    private final String clientRequestToken; // nullable — for idempotency

    public TransactWriteRequest(List<DynamoDBOperation> operations, String clientRequestToken) {
        this.operations = Collections.unmodifiableList(
                Objects.requireNonNull(operations, "operations must not be null"));
        this.clientRequestToken = clientRequestToken;
    }

    public List<DynamoDBOperation> getOperations() { return operations; }
    public String getClientRequestToken() { return clientRequestToken; }
}
