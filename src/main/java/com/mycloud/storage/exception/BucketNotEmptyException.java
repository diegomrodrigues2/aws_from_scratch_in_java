package com.mycloud.storage.exception;

public class BucketNotEmptyException extends StorageException {
    public BucketNotEmptyException(String bucketName) {
        super("Bucket is not empty: " + bucketName, "BucketNotEmpty", 409);
    }
}
