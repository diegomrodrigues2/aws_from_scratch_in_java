package com.mycloud.dynamodb.stream;

import java.util.Objects;

/**
 * Value object representing a position within a DynamoDB Stream shard.
 * Requirements: 12.7, 12.8
 */
public class ShardIterator {

    private final String shardId;
    /** The last sequence number read; null means "before the first record". */
    private final String sequenceNumber;
    private final IteratorType iteratorType;

    public ShardIterator(String shardId, String sequenceNumber, IteratorType iteratorType) {
        this.shardId = Objects.requireNonNull(shardId, "shardId must not be null");
        this.sequenceNumber = sequenceNumber;
        this.iteratorType = Objects.requireNonNull(iteratorType, "iteratorType must not be null");
    }

    public String getShardId() { return shardId; }

    /** May be null when the iterator points to the beginning of the shard. */
    public String getSequenceNumber() { return sequenceNumber; }

    public IteratorType getIteratorType() { return iteratorType; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShardIterator)) return false;
        ShardIterator that = (ShardIterator) o;
        return Objects.equals(shardId, that.shardId)
                && Objects.equals(sequenceNumber, that.sequenceNumber)
                && iteratorType == that.iteratorType;
    }

    @Override
    public int hashCode() {
        return Objects.hash(shardId, sequenceNumber, iteratorType);
    }
}
