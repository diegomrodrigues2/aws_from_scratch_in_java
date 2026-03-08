package com.mycloud.distributed.clock;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property-based test for the VectorClock transitivity property.
 *
 * <p><b>Validates: Requirement 10.10</b>
 *
 * <p>Property 7: Transitivity — for all VectorClocks (a, b, c),
 * if {@code a.compareTo(b) == HAPPENED_BEFORE} and {@code b.compareTo(c) == HAPPENED_BEFORE},
 * then {@code a.compareTo(c)} must equal {@code HAPPENED_BEFORE}.
 *
 * <p>The generator constructs valid happened-before chains deterministically:
 * given a random base clock {@code a}, clock {@code b} is derived by applying at least one
 * additional increment on any node (guaranteeing all entries of b ≥ a with at least one strictly
 * greater). Clock {@code c} is derived from {@code b} in the same way. This avoids rejection
 * sampling and always produces a valid (a → b → c) chain.
 */
class VectorClockTransitivityPropertyTest {

    private static final int SAMPLE_SIZE = 100;
    private static final long SEED = 42L;

    private static final String NODE_ID_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";

    // -------------------------------------------------------------------------
    // Property test
    // -------------------------------------------------------------------------

    /**
     * Verifies that happened-before is transitive across 100 randomly generated triples.
     */
    @Test
    void transitivityHoldsForAllHappenedBeforeTriples() {
        Random random = new Random(SEED);

        for (int i = 0; i < SAMPLE_SIZE; i++) {
            VectorClock a = generateBaseClock(random);
            VectorClock b = deriveStrictlyAfter(a, random);
            VectorClock c = deriveStrictlyAfter(b, random);

            assertHappenedBefore(a, b, "a must happen-before b (triple " + i + ")");
            assertHappenedBefore(b, c, "b must happen-before c (triple " + i + ")");
            assertHappenedBefore(a, c,
                    "transitivity violated: a must happen-before c when a→b and b→c (triple " + i
                            + "). a=" + a + ", b=" + b + ", c=" + c);
        }
    }

    // -------------------------------------------------------------------------
    // Assertion helper
    // -------------------------------------------------------------------------

    private void assertHappenedBefore(VectorClock earlier, VectorClock later, String message) {
        assertEquals(CausalOrder.HAPPENED_BEFORE, earlier.compareTo(later), message);
    }

    // -------------------------------------------------------------------------
    // Generators
    // -------------------------------------------------------------------------

    /**
     * Generates a random base clock with 1–5 nodes and small counter values.
     * An empty clock is also possible (scenario 0), which is a valid starting point.
     */
    private VectorClock generateBaseClock(Random random) {
        int nodeCount = random.nextInt(5); // 0–4 nodes
        VectorClock clock = new VectorClock();
        for (int i = 0; i < nodeCount; i++) {
            String nodeId = randomNodeId(random);
            int increments = 1 + random.nextInt(5);
            for (int j = 0; j < increments; j++) {
                clock = clock.increment(nodeId);
            }
        }
        return clock;
    }

    /**
     * Derives a new clock that is strictly after {@code base} in causal order.
     *
     * <p>Strategy: copy {@code base} and apply 1–3 additional increments on randomly chosen
     * nodes (which may be existing nodes or new ones). This guarantees every entry of the
     * result is ≥ the corresponding entry of {@code base}, with at least one strictly greater,
     * satisfying the happened-before definition.
     */
    private VectorClock deriveStrictlyAfter(VectorClock base, Random random) {
        VectorClock derived = base;
        int extraIncrements = 1 + random.nextInt(3); // at least 1 to ensure strict ordering
        for (int i = 0; i < extraIncrements; i++) {
            String nodeId = randomNodeId(random);
            derived = derived.increment(nodeId);
        }
        return derived;
    }

    // -------------------------------------------------------------------------
    // Node ID generator
    // -------------------------------------------------------------------------

    private String randomNodeId(Random random) {
        int length = 4 + random.nextInt(9); // 4–12 chars
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(NODE_ID_CHARS.charAt(random.nextInt(NODE_ID_CHARS.length())));
        }
        return sb.toString();
    }
}
