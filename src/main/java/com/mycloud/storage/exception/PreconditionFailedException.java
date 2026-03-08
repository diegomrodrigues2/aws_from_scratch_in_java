package com.mycloud.storage.exception;

public class PreconditionFailedException extends StorageException {
    public PreconditionFailedException(String message) {
        super(message, "PreconditionFailed", 412);
    }
}
