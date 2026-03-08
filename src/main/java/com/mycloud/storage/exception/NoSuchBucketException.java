package com.mycloud.storage.exception;

public class NoSuchBucketException extends StorageException {
    public NoSuchBucketException(String bucketName) {
        super("No such bucket: " + bucketName, "NoSuchBucket", 404);
    }
}
