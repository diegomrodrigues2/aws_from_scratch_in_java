package com.mycloud.dynamodb.storage;

import java.util.Objects;

/**
 * Defines an inclusive range over sort keys for range scan operations.
 * The endKey is optional (null means unbounded upper end).
 */
public class SortKeyRange {

    private final String startKey;
    private final String endKey; // nullable — unbounded if null

    public SortKeyRange(String startKey, String endKey) {
        this.startKey = Objects.requireNonNull(startKey, "startKey must not be null");
        this.endKey = endKey;
    }

    public String getStartKey() { return startKey; }

    /** May be null, indicating no upper bound. */
    public String getEndKey() { return endKey; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof SortKeyRange)) return false;
        SortKeyRange that = (SortKeyRange) o;
        return Objects.equals(startKey, that.startKey)
                && Objects.equals(endKey, that.endKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(startKey, endKey);
    }

    @Override
    public String toString() {
        return "SortKeyRange{startKey='" + startKey + "', endKey='" + endKey + "'}";
    }
}
