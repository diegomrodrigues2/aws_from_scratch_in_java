package com.mycloud.dynamodb.exception;

public class ItemCollectionSizeLimitExceededException extends DynamoDBException {

    public ItemCollectionSizeLimitExceededException(String partitionKey) {
        super("Item collection size limit (10 GB) exceeded for partition key: " + partitionKey);
    }
}
