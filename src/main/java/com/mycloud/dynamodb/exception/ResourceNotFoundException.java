package com.mycloud.dynamodb.exception;

public class ResourceNotFoundException extends DynamoDBException {

    public ResourceNotFoundException(String message) {
        super(message);
    }
}
