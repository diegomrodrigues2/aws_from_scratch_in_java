package com.mycloud.dynamodb.exception;

public class TableAlreadyExistsException extends DynamoDBException {

    public TableAlreadyExistsException(String tableName) {
        super("Table already exists: " + tableName);
    }
}
