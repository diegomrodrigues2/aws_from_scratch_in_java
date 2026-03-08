package com.mycloud.storage.exception;

public class InvalidPartOrderException extends StorageException {
    public InvalidPartOrderException(String message) {
        super(message, "InvalidPartOrder", 400);
    }
}
