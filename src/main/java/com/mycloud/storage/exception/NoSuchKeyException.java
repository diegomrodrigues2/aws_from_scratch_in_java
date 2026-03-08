package com.mycloud.storage.exception;

public class NoSuchKeyException extends StorageException {
    public NoSuchKeyException(String objectKey) {
        super("No such key: " + objectKey, "NoSuchKey", 404);
    }
}
