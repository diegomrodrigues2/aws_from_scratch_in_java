package com.mycloud.dynamodb.model;

import java.util.Objects;

public class SequenceNumberRange {

    private final String startingSequenceNumber;
    private final String endingSequenceNumber; // nullable — null means shard is still open

    public SequenceNumberRange(String startingSequenceNumber, String endingSequenceNumber) {
        this.startingSequenceNumber = Objects.requireNonNull(
                startingSequenceNumber, "startingSequenceNumber must not be null");
        this.endingSequenceNumber = endingSequenceNumber;
    }

    public String getStartingSequenceNumber() { return startingSequenceNumber; }
    /** Null when the shard is still open (no end boundary yet). */
    public String getEndingSequenceNumber() { return endingSequenceNumber; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SequenceNumberRange)) return false;
        SequenceNumberRange that = (SequenceNumberRange) o;
        return Objects.equals(startingSequenceNumber, that.startingSequenceNumber)
                && Objects.equals(endingSequenceNumber, that.endingSequenceNumber);
    }

    @Override
    public int hashCode() {
        return Objects.hash(startingSequenceNumber, endingSequenceNumber);
    }
}
