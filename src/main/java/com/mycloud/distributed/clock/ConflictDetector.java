package com.mycloud.distributed.clock;

import java.util.Objects;

/**
 * Detects write conflicts between two distributed events by comparing their VectorClocks.
 *
 * <p>A conflict exists when two events are concurrent — neither happened before the other —
 * meaning they were produced independently and may represent divergent state (Req 10.6).
 */
public class ConflictDetector {

    /**
     * Returns {@code true} when the two clocks are concurrent, indicating a conflict
     * that requires resolution (Req 10.6).
     *
     * @param a first VectorClock
     * @param b second VectorClock
     * @return true if a and b are concurrent (neither happened-before the other)
     */
    public boolean isConflict(VectorClock a, VectorClock b) {
        Objects.requireNonNull(a, "VectorClock a must not be null");
        Objects.requireNonNull(b, "VectorClock b must not be null");
        return a.compareTo(b) == CausalOrder.CONCURRENT;
    }
}
