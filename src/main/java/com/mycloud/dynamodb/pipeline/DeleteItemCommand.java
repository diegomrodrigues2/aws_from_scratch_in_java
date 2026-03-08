package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;

import java.util.Collections;
import java.util.Objects;

/** Command that removes an item from the storage engine. */
public class DeleteItemCommand implements WriteCommand {

    private final String partitionId;
    private final String partitionKey;
    private final String sortKey;
    private final long timestamp;

    public DeleteItemCommand(String partitionId, String partitionKey,
                             String sortKey, long timestamp) {
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
        this.timestamp = timestamp;
    }

    @Override
    public WALEntry toWALEntry(long lsn) {
        return new WALEntry(lsn, partitionId, OperationType.DELETE_ITEM,
                partitionKey, sortKey, Collections.emptyMap(), timestamp, "");
    }

    @Override
    public void apply(StorageNodeAdapter adapter) {
        adapter.deleteItem(partitionKey, sortKey);
    }

    public String getPartitionId() { return partitionId; }
    public String getPartitionKey() { return partitionKey; }
    public String getSortKey() { return sortKey; }
    public long getTimestamp() { return timestamp; }
}
