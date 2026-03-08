package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/** Command that stores or replaces an item in the storage engine. */
public class PutItemCommand implements WriteCommand {

    private final String partitionId;
    private final String partitionKey;
    private final String sortKey;
    private final Map<String, AttributeValue> item;
    private final long timestamp;

    public PutItemCommand(String partitionId, String partitionKey, String sortKey,
                          Map<String, AttributeValue> item, long timestamp) {
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
        this.item = item != null ? Collections.unmodifiableMap(item) : Collections.emptyMap();
        this.timestamp = timestamp;
    }

    @Override
    public WALEntry toWALEntry(long lsn) {
        return new WALEntry(lsn, partitionId, OperationType.PUT_ITEM,
                partitionKey, sortKey, item, timestamp, "");
    }

    @Override
    public void apply(StorageNodeAdapter adapter) {
        adapter.putItem(partitionKey, sortKey, item);
    }

    public String getPartitionId() { return partitionId; }
    public String getPartitionKey() { return partitionKey; }
    public String getSortKey() { return sortKey; }
    public Map<String, AttributeValue> getItem() { return item; }
    public long getTimestamp() { return timestamp; }
}
