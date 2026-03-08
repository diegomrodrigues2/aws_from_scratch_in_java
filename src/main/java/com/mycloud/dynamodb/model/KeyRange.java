package com.mycloud.dynamodb.model;

import java.util.Objects;

public class KeyRange {

    private final long startHash;
    private final long endHash;

    public KeyRange(long startHash, long endHash) {
        if (startHash > endHash) {
            throw new IllegalArgumentException("startHash must be <= endHash");
        }
        this.startHash = startHash;
        this.endHash = endHash;
    }

    public long getStartHash() {
        return startHash;
    }

    public long getEndHash() {
        return endHash;
    }

    public boolean contains(long hash) {
        return hash >= startHash && hash <= endHash;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof KeyRange)) return false;
        KeyRange that = (KeyRange) o;
        return startHash == that.startHash && endHash == that.endHash;
    }

    @Override
    public int hashCode() {
        return Objects.hash(startHash, endHash);
    }
}
