package com.mycloud.dynamodb.stream;

import com.mycloud.dynamodb.model.StreamShard;
import com.mycloud.dynamodb.model.StreamViewType;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Value object describing a DynamoDB Stream and its shards.
 * Requirements: 12.1, 12.7
 */
public class StreamDescription {

    private final String streamId;
    private final String tableId;
    private final StreamViewType streamViewType;
    private final List<StreamShard> shards;
    private final long createdAt;

    public StreamDescription(String streamId, String tableId,
                              StreamViewType streamViewType,
                              List<StreamShard> shards,
                              long createdAt) {
        this.streamId = Objects.requireNonNull(streamId, "streamId must not be null");
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.streamViewType = Objects.requireNonNull(streamViewType, "streamViewType must not be null");
        this.shards = Collections.unmodifiableList(
                Objects.requireNonNull(shards, "shards must not be null"));
        this.createdAt = createdAt;
    }

    public String getStreamId() { return streamId; }
    public String getTableId() { return tableId; }
    public StreamViewType getStreamViewType() { return streamViewType; }
    public List<StreamShard> getShards() { return shards; }
    public long getCreatedAt() { return createdAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StreamDescription)) return false;
        StreamDescription that = (StreamDescription) o;
        return createdAt == that.createdAt
                && Objects.equals(streamId, that.streamId)
                && Objects.equals(tableId, that.tableId)
                && streamViewType == that.streamViewType
                && Objects.equals(shards, that.shards);
    }

    @Override
    public int hashCode() {
        return Objects.hash(streamId, tableId, streamViewType, shards, createdAt);
    }
}
