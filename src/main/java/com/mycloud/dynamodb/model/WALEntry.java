package com.mycloud.dynamodb.model;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

public class WALEntry {

    private final long lsn;
    private final String partitionId;
    private final OperationType operationType;
    private final String partitionKey;
    private final String sortKey; // nullable
    private final Map<String, AttributeValue> item;
    private final long timestamp;
    private final String checksum;

    public WALEntry(long lsn, String partitionId, OperationType operationType,
                    String partitionKey, String sortKey, Map<String, AttributeValue> item,
                    long timestamp, String checksum) {
        this.lsn = lsn;
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.operationType = Objects.requireNonNull(operationType, "operationType must not be null");
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
        this.item = item != null ? Collections.unmodifiableMap(item) : Collections.emptyMap();
        this.timestamp = timestamp;
        this.checksum = Objects.requireNonNull(checksum, "checksum must not be null");
    }

    public long getLsn() { return lsn; }
    public String getPartitionId() { return partitionId; }
    public OperationType getOperationType() { return operationType; }
    public String getPartitionKey() { return partitionKey; }
    /** May be null for tables without a sort key. */
    public String getSortKey() { return sortKey; }
    public Map<String, AttributeValue> getItem() { return item; }
    public long getTimestamp() { return timestamp; }
    public String getChecksum() { return checksum; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof WALEntry)) return false;
        WALEntry that = (WALEntry) o;
        return lsn == that.lsn && timestamp == that.timestamp
                && Objects.equals(partitionId, that.partitionId)
                && operationType == that.operationType
                && Objects.equals(partitionKey, that.partitionKey)
                && Objects.equals(sortKey, that.sortKey)
                && Objects.equals(item, that.item)
                && Objects.equals(checksum, that.checksum);
    }

    @Override
    public int hashCode() {
        return Objects.hash(lsn, partitionId, operationType, partitionKey, sortKey, item, timestamp, checksum);
    }
}
