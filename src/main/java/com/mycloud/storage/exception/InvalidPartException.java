package com.mycloud.storage.exception;

public class InvalidPartException extends StorageException {
    public InvalidPartException(String message) {
        super(message, "InvalidPart", 400);
    }
}
