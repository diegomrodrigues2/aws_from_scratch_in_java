package com.mycloud.compute.storage;

/**
 * Checked exception thrown when a storage allocation or configuration operation fails.
 * Examples: volume already attached, AZ mismatch, volume not found.
 * Requirements: 6.4, 6.5, 6.6, 6.11
 */
public class StorageException extends Exception {

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
