package com.mycloud.web;

/**
 * Thrown when no active lease exists for the requested lock key.
 */
public class LockNotFoundException extends NotFoundException {

    public LockNotFoundException(String lockKey) {
        super("LockNotFoundException", "No active lease found for lock '" + lockKey + "'");
    }
}
