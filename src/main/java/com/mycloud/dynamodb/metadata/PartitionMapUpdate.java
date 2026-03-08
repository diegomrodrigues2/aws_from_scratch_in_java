package com.mycloud.dynamodb.metadata;

import java.util.Objects;

/**
 * Value object representing an update to the partition map.
 * Used by MetadataService.updatePartitionMap to apply ADD, UPDATE, or REMOVE operations.
 *
 * Requirements: 3.3
 */
public class PartitionMapUpdate {

    public enum UpdateType {
        ADD,
        UPDATE,
        REMOVE
    }

    private final String partitionId;
    private final long keyRangeStart;
    private final PartitionInfo partitionInfo;
    private final UpdateType updateType;

    public PartitionMapUpdate(String partitionId, long keyRangeStart,
                              PartitionInfo partitionInfo, UpdateType updateType) {
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.keyRangeStart = keyRangeStart;
        this.partitionInfo = partitionInfo;
        this.updateType = Objects.requireNonNull(updateType, "updateType must not be null");
    }

    public String getPartitionId() { return partitionId; }
    public long getKeyRangeStart() { return keyRangeStart; }
    /** May be null for REMOVE operations. */
    public PartitionInfo getPartitionInfo() { return partitionInfo; }
    public UpdateType getUpdateType() { return updateType; }
}
