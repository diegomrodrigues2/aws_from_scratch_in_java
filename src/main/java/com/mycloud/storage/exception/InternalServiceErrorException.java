package com.mycloud.storage.exception;

public class InternalServiceErrorException extends StorageException {
    public InternalServiceErrorException(String message) {
        super(message, "InternalError", 500);
    }

    public InternalServiceErrorException(String message, Throwable cause) {
        super(message, "InternalError", 500, cause);
    }
}
