package com.mycloud.storage.exception;

public class BadDigestException extends StorageException {
    public BadDigestException(String message) {
        super(message, "BadDigest", 400);
    }
}
