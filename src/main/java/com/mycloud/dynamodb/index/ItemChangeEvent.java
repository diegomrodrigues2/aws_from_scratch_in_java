package com.mycloud.dynamodb.index;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.OperationType;

import java.util.Map;
import java.util.Objects;

/**
 * Value object representing a change to an item in a table.
 * Used by {@link IndexManager#onItemChanged(ItemChangeEvent)} to keep LSIs in sync.
 *
 * <p>Satisfies Requirements 10.3.
 */
public class ItemChangeEvent {

    private final String tableId;
    private final String partitionKey;
    private final String sortKey;
    /** Null for INSERT operations. */
    private final Map<String, AttributeValue> oldItem;
    /** Null for DELETE operations. */
    private final Map<String, AttributeValue> newItem;
    private final OperationType operationType;

    public ItemChangeEvent(String tableId, String partitionKey, String sortKey,
                           Map<String, AttributeValue> oldItem,
                           Map<String, AttributeValue> newItem,
                           OperationType operationType) {
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
        this.oldItem = oldItem;
        this.newItem = newItem;
        this.operationType = Objects.requireNonNull(operationType, "operationType must not be null");
    }

    public String getTableId() { return tableId; }
    public String getPartitionKey() { return partitionKey; }
    public String getSortKey() { return sortKey; }
    public Map<String, AttributeValue> getOldItem() { return oldItem; }
    public Map<String, AttributeValue> getNewItem() { return newItem; }
    public OperationType getOperationType() { return operationType; }
}
