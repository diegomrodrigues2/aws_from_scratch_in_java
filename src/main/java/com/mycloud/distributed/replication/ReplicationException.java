package com.mycloud.distributed.replication;

/**
 * Thrown when a replication operation fails (e.g. quorum not reached within timeout).
 */
public class ReplicationException extends Exception {

    public ReplicationException(String message) {
        super(message);
    }

    public ReplicationException(String message, Throwable cause) {
        super(message, cause);
    }
}
