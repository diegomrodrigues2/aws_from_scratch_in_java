package com.mycloud.distributed.clock;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.HashSet;

/**
 * Immutable vector clock that tracks causal ordering of events across distributed nodes.
 *
 * <p>Each entry maps a node identifier to the number of events observed at that node.
 * All mutating operations (increment, merge) return new instances — the original is never modified.
 *
 * <p>Causal ordering rules (Req 10.5):
 * <ul>
 *   <li>a HAPPENED_BEFORE b  — every entry of a ≤ corresponding entry of b, and at least one is strictly less</li>
 *   <li>a HAPPENED_AFTER b   — every entry of a ≥ corresponding entry of b, and at least one is strictly greater</li>
 *   <li>CONCURRENT           — neither of the above holds</li>
 * </ul>
 */
public final class VectorClock {

    private final Map<String, Long> clock; // nodeId → logical counter

    /** Creates an empty vector clock. */
    public VectorClock() {
        this.clock = Collections.emptyMap();
    }

    private VectorClock(Map<String, Long> clock) {
        this.clock = Collections.unmodifiableMap(new HashMap<>(clock));
    }

    /**
     * Package-private factory used by {@link VectorClockCodec} to reconstruct a VectorClock
     * directly from a deserialized map without repeated increments.
     */
    static VectorClock fromMap(Map<String, Long> entries) {
        return new VectorClock(entries);
    }

    // -------------------------------------------------------------------------
    // Mutating operations (return new instances — immutable design)
    // -------------------------------------------------------------------------

    /**
     * Returns a new VectorClock with the counter for {@code nodeId} incremented by 1 (Req 10.2).
     *
     * @param nodeId the identifier of the local node
     * @return new VectorClock with the incremented counter
     */
    public VectorClock increment(String nodeId) {
        Objects.requireNonNull(nodeId, "nodeId must not be null");
        Map<String, Long> updated = new HashMap<>(clock);
        updated.merge(nodeId, 1L, Long::sum);
        return new VectorClock(updated);
    }

    /**
     * Merges this clock with {@code received} following the receive-message rule (Req 10.4):
     * for each nodeId, take max(local, received), then increment the local node's counter by 1.
     *
     * @param received  the VectorClock attached to the incoming message
     * @param localNodeId the identifier of the receiving node
     * @return new VectorClock after merge and local increment
     */
    public VectorClock merge(VectorClock received, String localNodeId) {
        Objects.requireNonNull(received, "received clock must not be null");
        Objects.requireNonNull(localNodeId, "localNodeId must not be null");

        Set<String> allNodes = new HashSet<>(clock.keySet());
        allNodes.addAll(received.clock.keySet());

        Map<String, Long> merged = new HashMap<>();
        for (String node : allNodes) {
            long localValue = clock.getOrDefault(node, 0L);
            long receivedValue = received.clock.getOrDefault(node, 0L);
            merged.put(node, Math.max(localValue, receivedValue));
        }

        // Increment local node after merge (Req 10.4)
        merged.merge(localNodeId, 1L, Long::sum);
        return new VectorClock(merged);
    }

    /**
     * Merges two clocks without a local increment — used for idempotence checks and
     * internal utilities. Takes max(local, other) for every entry.
     *
     * @param other the other VectorClock
     * @return new VectorClock with element-wise maximum
     */
    public VectorClock merge(VectorClock other) {
        Objects.requireNonNull(other, "other clock must not be null");

        Set<String> allNodes = new HashSet<>(clock.keySet());
        allNodes.addAll(other.clock.keySet());

        Map<String, Long> merged = new HashMap<>();
        for (String node : allNodes) {
            long localValue = clock.getOrDefault(node, 0L);
            long otherValue = other.clock.getOrDefault(node, 0L);
            merged.put(node, Math.max(localValue, otherValue));
        }
        return new VectorClock(merged);
    }

    // -------------------------------------------------------------------------
    // Causal ordering
    // -------------------------------------------------------------------------

    /**
     * Determines the causal relationship between this clock and {@code other} (Req 10.5).
     *
     * @param other the clock to compare against
     * @return HAPPENED_BEFORE, HAPPENED_AFTER, or CONCURRENT
     */
    public CausalOrder compareTo(VectorClock other) {
        Objects.requireNonNull(other, "other clock must not be null");

        boolean thisLessOrEqual = isLessOrEqualTo(other);
        boolean otherLessOrEqual = other.isLessOrEqualTo(this);

        if (thisLessOrEqual && !otherLessOrEqual) {
            return CausalOrder.HAPPENED_BEFORE;
        }
        if (otherLessOrEqual && !thisLessOrEqual) {
            return CausalOrder.HAPPENED_AFTER;
        }
        // Both ≤ each other means all entries are equal — treat as CONCURRENT
        // (same logical time, no strict ordering)
        return CausalOrder.CONCURRENT;
    }

    /**
     * Returns true if every entry of this clock is ≤ the corresponding entry of {@code other}.
     * Missing entries are treated as 0.
     */
    private boolean isLessOrEqualTo(VectorClock other) {
        for (Map.Entry<String, Long> entry : clock.entrySet()) {
            long otherValue = other.clock.getOrDefault(entry.getKey(), 0L);
            if (entry.getValue() > otherValue) {
                return false;
            }
        }
        return true;
    }

    // -------------------------------------------------------------------------
    // Accessors
    // -------------------------------------------------------------------------

    /** Returns an unmodifiable view of the internal clock map. */
    public Map<String, Long> getClock() {
        return clock;
    }

    /** Returns the counter for the given node, or 0 if not present. */
    public long getCounter(String nodeId) {
        return clock.getOrDefault(nodeId, 0L);
    }

    // -------------------------------------------------------------------------
    // equals / hashCode / toString
    // -------------------------------------------------------------------------

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof VectorClock)) return false;
        VectorClock other = (VectorClock) obj;
        return clock.equals(other.clock);
    }

    @Override
    public int hashCode() {
        return clock.hashCode();
    }

    @Override
    public String toString() {
        return "VectorClock" + clock;
    }
}
