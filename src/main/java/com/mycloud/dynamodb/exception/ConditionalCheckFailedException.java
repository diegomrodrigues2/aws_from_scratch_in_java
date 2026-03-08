package com.mycloud.dynamodb.exception;

public class ConditionalCheckFailedException extends DynamoDBException {

    public ConditionalCheckFailedException(String message) {
        super(message);
    }
}
