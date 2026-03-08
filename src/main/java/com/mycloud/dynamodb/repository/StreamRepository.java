package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.model.StreamRecord;

import java.util.List;

/**
 * Repository for DynamoDB Streams record persistence with 24-hour retention.
 * Requirements: 12.1, 12.6
 */
public interface StreamRepository {

    /** Appends a stream record to the given shard. */
    void saveRecord(String shardId, StreamRecord record);

    /**
     * Returns up to {@code limit} records from the given shard whose sequence number
     * is strictly greater than {@code afterSequenceNumber}.
     * Pass {@code null} or empty string to start from the beginning.
     */
    List<StreamRecord> getRecords(String shardId, String afterSequenceNumber, int limit);

    /** Removes all records with a timestamp strictly before the given epoch-millis value. */
    void expireRecordsBefore(long timestampMillis);
}
