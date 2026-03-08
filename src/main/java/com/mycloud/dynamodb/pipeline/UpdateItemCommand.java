package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * Command that updates an item's attributes.
 * Modeled as a full replace at the storage layer via {@code putItem}.
 */
public class UpdateItemCommand implements WriteCommand {

    private final String partitionId;
    private final String partitionKey;
    private final String sortKey;
    private final Map<String, AttributeValue> updatedAttributes;
    private final long timestamp;

    public UpdateItemCommand(String partitionId, String partitionKey, String sortKey,
                             Map<String, AttributeValue> updatedAttributes, long timestamp) {
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
        this.updatedAttributes = updatedAttributes != null
                ? Collections.unmodifiableMap(updatedAttributes)
                : Collections.emptyMap();
        this.timestamp = timestamp;
    }

    @Override
    public WALEntry toWALEntry(long lsn) {
        return new WALEntry(lsn, partitionId, OperationType.UPDATE_ITEM,
                partitionKey, sortKey, updatedAttributes, timestamp, "");
    }

    @Override
    public void apply(StorageNodeAdapter adapter) {
        adapter.putItem(partitionKey, sortKey, updatedAttributes);
    }

    public String getPartitionId() { return partitionId; }
    public String getPartitionKey() { return partitionKey; }
    public String getSortKey() { return sortKey; }
    public Map<String, AttributeValue> getUpdatedAttributes() { return updatedAttributes; }
    public long getTimestamp() { return timestamp; }
}
