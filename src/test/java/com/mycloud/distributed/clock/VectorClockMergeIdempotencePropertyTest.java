package com.mycloud.distributed.clock;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property-based test for the VectorClock merge idempotence property.
 *
 * <p><b>Validates: Requisito 10.11</b>
 *
 * <p>Property 8: Idempotência — for all VectorClock a, {@code a.merge(a)} produces
 * a VectorClock equivalent to a.
 */
class VectorClockMergeIdempotencePropertyTest {

    private static final int SAMPLE_SIZE = 100;
    private static final long SEED = 42L;

    private static final String NODE_ID_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";

    // -------------------------------------------------------------------------
    // Property test
    // -------------------------------------------------------------------------

    @Test
    void mergeIdempotenceHoldsForAllVectorClocks() {
        Random random = new Random(SEED);

        for (int i = 0; i < SAMPLE_SIZE; i++) {
            VectorClock a = generateVectorClock(random);
            assertMergeIdempotence(a);
        }
    }

    // -------------------------------------------------------------------------
    // Idempotence assertion
    // -------------------------------------------------------------------------

    private void assertMergeIdempotence(VectorClock a) {
        VectorClock merged = a.merge(a);

        assertEquals(a, merged,
                "merge(a, a) must produce a VectorClock equivalent to a. "
                        + "Original: " + a + ", Merged: " + merged);
    }

    // -------------------------------------------------------------------------
    // Generators
    // -------------------------------------------------------------------------

    private VectorClock generateVectorClock(Random random) {
        int scenario = random.nextInt(5);
        return switch (scenario) {
            case 0 -> new VectorClock(); // empty clock
            case 1 -> generateClockWithNodes(random, 1, 1);
            case 2 -> generateClockWithNodes(random, 2, 5);
            case 3 -> generateClockWithNodes(random, 6, 15);
            case 4 -> generateClockWithLargeCounters(random);
            default -> new VectorClock();
        };
    }

    private VectorClock generateClockWithNodes(Random random, int minNodes, int maxNodes) {
        int nodeCount = minNodes + random.nextInt(maxNodes - minNodes + 1);
        VectorClock clock = new VectorClock();
        for (int i = 0; i < nodeCount; i++) {
            String nodeId = randomNodeId(random);
            long increments = 1 + (Math.abs(random.nextLong()) % 50L);
            for (long j = 0; j < increments; j++) {
                clock = clock.increment(nodeId);
            }
        }
        return clock;
    }

    private VectorClock generateClockWithLargeCounters(Random random) {
        int nodeCount = 1 + random.nextInt(4);
        Map<String, Long> entries = new HashMap<>();
        for (int i = 0; i < nodeCount; i++) {
            String nodeId = randomNodeId(random);
            long counter = 1 + (Math.abs(random.nextLong()) % 1_000_000L);
            entries.put(nodeId, counter);
        }
        return VectorClock.fromMap(entries);
    }

    private String randomNodeId(Random random) {
        int length = 4 + random.nextInt(13); // 4–16 chars
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(NODE_ID_CHARS.charAt(random.nextInt(NODE_ID_CHARS.length())));
        }
        return sb.toString();
    }
}
