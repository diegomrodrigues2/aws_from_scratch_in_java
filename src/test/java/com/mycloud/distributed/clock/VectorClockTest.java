package com.mycloud.distributed.clock;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link VectorClock} and {@link ConflictDetector}.
 *
 * <p>Covers requirements 10.1–10.6:
 * <ul>
 *   <li>10.1 — VectorClock maintains a map of nodeId → counter</li>
 *   <li>10.2 — increment(nodeId) increments the local counter by exactly 1</li>
 *   <li>10.3 — sending a message attaches the current clock (tested via increment behavior)</li>
 *   <li>10.4 — merge(received, localNodeId) takes element-wise max then increments localNodeId</li>
 *   <li>10.5 — compareTo returns HAPPENED_BEFORE, HAPPENED_AFTER, or CONCURRENT correctly</li>
 *   <li>10.6 — ConflictDetector signals conflict when two clocks are CONCURRENT</li>
 * </ul>
 */
class VectorClockTest {

    // -------------------------------------------------------------------------
    // Req 10.1 — VectorClock maintains a map of nodeId → counter
    // -------------------------------------------------------------------------

    @Test
    void emptyClockHasNoEntries() {
        VectorClock clock = new VectorClock();

        assertTrue(clock.getClock().isEmpty());
    }

    // -------------------------------------------------------------------------
    // Req 10.2 — increment(nodeId) increments the local counter by exactly 1
    // -------------------------------------------------------------------------

    @Test
    void incrementOnEmptyClockCreatesEntryWithCounterOne() {
        VectorClock clock = new VectorClock().increment("node-A");

        assertEquals(1L, clock.getCounter("node-A"));
    }

    @Test
    void incrementOnExistingNodeIncrementsByExactlyOne() {
        VectorClock clock = new VectorClock()
                .increment("node-A")
                .increment("node-A");

        assertEquals(2L, clock.getCounter("node-A"));
    }

    @Test
    void incrementOnDifferentNodesAreIndependent() {
        VectorClock clock = new VectorClock()
                .increment("node-A")
                .increment("node-B")
                .increment("node-A");

        assertEquals(2L, clock.getCounter("node-A"));
        assertEquals(1L, clock.getCounter("node-B"));
    }

    @Test
    void incrementIsImmutableOriginalUnchanged() {
        VectorClock original = new VectorClock();
        original.increment("node-A");

        assertEquals(0L, original.getCounter("node-A"));
    }

    // -------------------------------------------------------------------------
    // Req 10.4 — merge(other): element-wise max, no local increment
    // -------------------------------------------------------------------------

    @Test
    void mergeWithoutLocalNodeIdTakesElementWiseMax() {
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 3L, "node-B", 1L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 1L, "node-B", 5L));

        VectorClock merged = a.merge(b);

        assertEquals(3L, merged.getCounter("node-A"));
        assertEquals(5L, merged.getCounter("node-B"));
    }

    @Test
    void mergeWithoutLocalNodeIdDoesNotIncrementAnyCounter() {
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 2L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 2L));

        VectorClock merged = a.merge(b);

        assertEquals(2L, merged.getCounter("node-A"));
    }

    // -------------------------------------------------------------------------
    // Req 10.4 — merge(received, localNodeId): element-wise max + increment localNodeId
    // -------------------------------------------------------------------------

    @Test
    void mergeWithLocalNodeIdTakesMaxThenIncrementsLocalNode() {
        VectorClock local    = VectorClock.fromMap(Map.of("node-A", 2L, "node-B", 1L));
        VectorClock received = VectorClock.fromMap(Map.of("node-A", 1L, "node-B", 3L));

        VectorClock result = local.merge(received, "node-A");

        // max(2,1)=2 then +1 for local node-A → 3
        assertEquals(3L, result.getCounter("node-A"));
        // max(1,3)=3, no increment for node-B
        assertEquals(3L, result.getCounter("node-B"));
    }

    @Test
    void mergeWithDisjointNodeSetsCombinesAllNodes() {
        VectorClock local    = VectorClock.fromMap(Map.of("node-A", 2L));
        VectorClock received = VectorClock.fromMap(Map.of("node-B", 4L));

        VectorClock result = local.merge(received, "node-A");

        // node-A: max(2,0)=2 then +1 → 3
        assertEquals(3L, result.getCounter("node-A"));
        // node-B: max(0,4)=4, no increment
        assertEquals(4L, result.getCounter("node-B"));
    }

    // -------------------------------------------------------------------------
    // Req 10.5 — compareTo: HAPPENED_BEFORE, HAPPENED_AFTER, CONCURRENT
    // -------------------------------------------------------------------------

    @Test
    void happenedBeforeWhenAllEntriesLessOrEqualAndAtLeastOneStrictlyLess() {
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 1L, "node-B", 2L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 2L, "node-B", 3L));

        assertEquals(CausalOrder.HAPPENED_BEFORE, a.compareTo(b));
    }

    @Test
    void happenedAfterIsSymmetricToHappenedBefore() {
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 2L, "node-B", 3L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 1L, "node-B", 2L));

        assertEquals(CausalOrder.HAPPENED_AFTER, a.compareTo(b));
    }

    @Test
    void concurrentWhenNeitherHappenedBeforeNorAfter() {
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 2L, "node-B", 1L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 1L, "node-B", 2L));

        assertEquals(CausalOrder.CONCURRENT, a.compareTo(b));
    }

    @Test
    void equalClocksAreConcurrent() {
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 3L, "node-B", 2L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 3L, "node-B", 2L));

        assertEquals(CausalOrder.CONCURRENT, a.compareTo(b));
    }

    @Test
    void emptyClockHappenedBeforeNonEmptyClock() {
        VectorClock empty    = new VectorClock();
        VectorClock nonEmpty = VectorClock.fromMap(Map.of("node-A", 1L));

        assertEquals(CausalOrder.HAPPENED_BEFORE, empty.compareTo(nonEmpty));
    }

    // -------------------------------------------------------------------------
    // Req 10.6 — ConflictDetector signals conflict when clocks are CONCURRENT
    // -------------------------------------------------------------------------

    @Test
    void conflictDetectorReturnsTrueForConcurrentClocks() {
        ConflictDetector detector = new ConflictDetector();
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 2L, "node-B", 1L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 1L, "node-B", 2L));

        assertTrue(detector.isConflict(a, b));
    }

    @Test
    void conflictDetectorReturnsFalseWhenAHappenedBeforeB() {
        ConflictDetector detector = new ConflictDetector();
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 1L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 2L));

        assertFalse(detector.isConflict(a, b));
    }

    @Test
    void conflictDetectorReturnsFalseWhenAHappenedAfterB() {
        ConflictDetector detector = new ConflictDetector();
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 3L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 1L));

        assertFalse(detector.isConflict(a, b));
    }

    @Test
    void conflictDetectorReturnsTrueForEqualClocks() {
        ConflictDetector detector = new ConflictDetector();
        VectorClock a = VectorClock.fromMap(Map.of("node-A", 2L));
        VectorClock b = VectorClock.fromMap(Map.of("node-A", 2L));

        // Equal clocks are CONCURRENT (same logical time, no strict ordering)
        assertTrue(detector.isConflict(a, b));
    }

    // -------------------------------------------------------------------------
    // Req 10.3 / 10.5 — Typical distributed scenario: two nodes diverge → concurrent
    // -------------------------------------------------------------------------

    @Test
    void twoNodesDivergingIndependentlyProduceConcurrentClocks() {
        // Both nodes start from the same base state
        VectorClock base = VectorClock.fromMap(Map.of("node-A", 1L, "node-B", 1L));

        // node-A advances independently
        VectorClock afterNodeA = base.increment("node-A");

        // node-B advances independently (from the same base, not from afterNodeA)
        VectorClock afterNodeB = base.increment("node-B");

        assertEquals(CausalOrder.CONCURRENT, afterNodeA.compareTo(afterNodeB));
        assertTrue(new ConflictDetector().isConflict(afterNodeA, afterNodeB));
    }
}
