package com.mycloud.dynamodb.metadata;

import java.util.Objects;

/**
 * Event emitted by MetadataService when the partition map changes.
 * Consumed by PartitionMapObserver implementations (e.g., RequestRouter cache invalidation).
 *
 * Requirements: 3.3, 3.4
 */
public class PartitionMapChangeEvent {

    private final String tableId;
    private final String partitionId;
    private final String changeType;
    private final long newVersion;

    public PartitionMapChangeEvent(String tableId, String partitionId,
                                   String changeType, long newVersion) {
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.changeType = Objects.requireNonNull(changeType, "changeType must not be null");
        this.newVersion = newVersion;
    }

    public String getTableId() { return tableId; }
    public String getPartitionId() { return partitionId; }
    public String getChangeType() { return changeType; }
    public long getNewVersion() { return newVersion; }
}
