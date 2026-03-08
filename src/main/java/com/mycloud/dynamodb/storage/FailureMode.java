package com.mycloud.dynamodb.storage;

/**
 * Configurable failure modes for {@link MockStorageNodeAdapter}.
 * Used to simulate storage node failures in replication pipeline tests.
 */
public enum FailureMode {
    /** Normal operation — no failures injected. */
    NONE,
    /** Simulates a timeout on write operations. */
    TIMEOUT,
    /** Simulates a node crash — node is considered unavailable. */
    CRASH,
    /** Simulates a disk-full condition — writes are rejected. */
    DISK_FULL
}
