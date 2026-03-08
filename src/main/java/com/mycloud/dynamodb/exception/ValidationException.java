package com.mycloud.dynamodb.exception;

public class ValidationException extends DynamoDBException {

    public ValidationException(String message) {
        super(message);
    }
}
