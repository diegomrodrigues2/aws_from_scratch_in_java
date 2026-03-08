package com.mycloud.dynamodb.exception;

public class InternalServiceErrorException extends DynamoDBException {

    public InternalServiceErrorException(String message) {
        super(message);
    }

    public InternalServiceErrorException(String message, Throwable cause) {
        super(message, cause);
    }
}
