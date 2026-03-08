package com.mycloud.dynamodb.stream;

/**
 * Shard iterator types for DynamoDB Streams consumption.
 * Requirements: 12.7, 12.8
 */
public enum IteratorType {
    /** Start from the oldest record in the shard. */
    TRIM_HORIZON,
    /** Start from the next record written after the iterator is obtained. */
    LATEST,
    /** Start at the record with the given sequence number. */
    AT_SEQUENCE_NUMBER,
    /** Start after the record with the given sequence number. */
    AFTER_SEQUENCE_NUMBER
}
