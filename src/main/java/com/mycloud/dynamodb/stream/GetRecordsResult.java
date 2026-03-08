package com.mycloud.dynamodb.stream;

import com.mycloud.dynamodb.model.StreamRecord;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Result of a {@code getRecords} call on a DynamoDB Stream shard.
 * Requirements: 12.7, 12.8
 */
public class GetRecordsResult {

    private final List<StreamRecord> records;
    /** Null when the shard is exhausted (closed/split) and there are no more records. */
    private final ShardIterator nextShardIterator;

    public GetRecordsResult(List<StreamRecord> records, ShardIterator nextShardIterator) {
        this.records = Collections.unmodifiableList(
                Objects.requireNonNull(records, "records must not be null"));
        this.nextShardIterator = nextShardIterator;
    }

    public List<StreamRecord> getRecords() { return records; }

    /** May be null when the shard is exhausted. */
    public ShardIterator getNextShardIterator() { return nextShardIterator; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GetRecordsResult)) return false;
        GetRecordsResult that = (GetRecordsResult) o;
        return Objects.equals(records, that.records)
                && Objects.equals(nextShardIterator, that.nextShardIterator);
    }

    @Override
    public int hashCode() {
        return Objects.hash(records, nextShardIterator);
    }
}
