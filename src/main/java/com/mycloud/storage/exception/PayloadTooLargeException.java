package com.mycloud.storage.exception;

public class PayloadTooLargeException extends StorageException {
    public PayloadTooLargeException(long sizeBytes) {
        super("Payload too large for single upload: " + sizeBytes, "PayloadTooLarge", 413);
    }
}
