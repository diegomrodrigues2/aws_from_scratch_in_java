package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;

/**
 * Command pattern interface for write operations.
 * Each implementation encapsulates a single mutation (put, delete, update)
 * and knows how to serialize itself as a WAL entry and apply itself to storage.
 *
 * <p>Satisfies Requirements 4.4, 9.8, 16.5.
 */
public interface WriteCommand {

    /** Serialize this command as a WAL entry with the given log sequence number. */
    WALEntry toWALEntry(long lsn);

    /** Apply this command to the given storage node. */
    void apply(StorageNodeAdapter adapter);
}
