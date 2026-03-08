package com.mycloud.lock;

import java.util.Objects;

/**
 * Monotonically increasing token used to prevent stale operations from "zombie" lock holders.
 *
 * <p>Each time a lock is granted (or re-granted after expiry), the LockManager issues a new
 * FencingToken with a strictly higher value than any previously issued token for that key.
 * Downstream services must reject operations carrying a token whose value is lower than the
 * last token they have seen, ensuring only the current lock holder can make progress.
 *
 * <p>Requirements: 6.5, 6.6, 6.8
 */
public final class FencingToken implements Comparable<FencingToken> {

    private final long value;

    public FencingToken(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("FencingToken value must be non-negative, got: " + value);
        }
        this.value = value;
    }

    /** Returns the raw monotonic counter value of this token. */
    public long getValue() {
        return value;
    }

    /**
     * Returns {@code true} if this token was issued more recently than {@code other},
     * i.e. its value is strictly greater.
     */
    public boolean isNewerThan(FencingToken other) {
        Objects.requireNonNull(other, "other must not be null");
        return this.value > other.value;
    }

    @Override
    public int compareTo(FencingToken other) {
        Objects.requireNonNull(other, "other must not be null");
        return Long.compare(this.value, other.value);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof FencingToken)) return false;
        FencingToken other = (FencingToken) obj;
        return this.value == other.value;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(value);
    }

    @Override
    public String toString() {
        return "FencingToken{value=" + value + "}";
    }
}
