package com.mycloud.storage.exception;

public class SlowDownException extends StorageException {
    public SlowDownException(String message) {
        super(message, "SlowDown", 503);
    }
}
