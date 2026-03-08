package com.mycloud.dynamodb.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class StreamShard {

    private final String shardId;
    private final String streamId;
    private final String parentShardId; // nullable — null for root shards
    private final SequenceNumberRange sequenceRange;
    private final List<StreamRecord> records;

    public StreamShard(String shardId, String streamId, String parentShardId,
                       SequenceNumberRange sequenceRange, List<StreamRecord> records) {
        this.shardId = Objects.requireNonNull(shardId, "shardId must not be null");
        this.streamId = Objects.requireNonNull(streamId, "streamId must not be null");
        this.parentShardId = parentShardId;
        this.sequenceRange = Objects.requireNonNull(sequenceRange, "sequenceRange must not be null");
        this.records = Collections.unmodifiableList(
                Objects.requireNonNull(records, "records must not be null"));
    }

    public String getShardId() { return shardId; }
    public String getStreamId() { return streamId; }
    /** Null for root shards (no parent). */
    public String getParentShardId() { return parentShardId; }
    public SequenceNumberRange getSequenceRange() { return sequenceRange; }
    public List<StreamRecord> getRecords() { return records; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StreamShard)) return false;
        StreamShard that = (StreamShard) o;
        return Objects.equals(shardId, that.shardId)
                && Objects.equals(streamId, that.streamId)
                && Objects.equals(parentShardId, that.parentShardId)
                && Objects.equals(sequenceRange, that.sequenceRange)
                && Objects.equals(records, that.records);
    }

    @Override
    public int hashCode() {
        return Objects.hash(shardId, streamId, parentShardId, sequenceRange, records);
    }
}
