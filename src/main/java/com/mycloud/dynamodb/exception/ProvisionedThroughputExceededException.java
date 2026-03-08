package com.mycloud.dynamodb.exception;

public class ProvisionedThroughputExceededException extends DynamoDBException {

    public ProvisionedThroughputExceededException(String tableId) {
        super("Provisioned throughput exceeded for table: " + tableId);
    }
}
