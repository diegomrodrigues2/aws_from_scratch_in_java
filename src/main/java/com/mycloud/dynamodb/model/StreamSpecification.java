package com.mycloud.dynamodb.model;

import java.util.Objects;

public class StreamSpecification {

    private final boolean streamEnabled;
    private final StreamViewType streamViewType; // nullable when streamEnabled=false

    public StreamSpecification(boolean streamEnabled, StreamViewType streamViewType) {
        this.streamEnabled = streamEnabled;
        this.streamViewType = streamViewType;
    }

    public boolean isStreamEnabled() { return streamEnabled; }
    /** May be null when streams are disabled. */
    public StreamViewType getStreamViewType() { return streamViewType; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StreamSpecification)) return false;
        StreamSpecification that = (StreamSpecification) o;
        return streamEnabled == that.streamEnabled
                && streamViewType == that.streamViewType;
    }

    @Override
    public int hashCode() {
        return Objects.hash(streamEnabled, streamViewType);
    }
}
