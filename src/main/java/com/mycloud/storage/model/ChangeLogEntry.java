package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.OperationType;

import java.util.Objects;

public record ChangeLogEntry(
        String entryId,
        String bucketId,
        String objectKey,
        String versionId,
        OperationType operationType,
        String manifestRef,
        String sourceRegion,
        long timestampHlc,
        String shardId,
        long sequenceNumber
) {
    public ChangeLogEntry {
        Objects.requireNonNull(entryId, "entryId must not be null");
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(operationType, "operationType must not be null");
        Objects.requireNonNull(shardId, "shardId must not be null");
    }
}
