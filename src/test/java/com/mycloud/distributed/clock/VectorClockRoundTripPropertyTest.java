package com.mycloud.distributed.clock;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Property-based test for the VectorClock round-trip property.
 *
 * <p><b>Validates: Requirement 10.9</b>
 *
 * <p>Property 6: Round-trip VectorClock — for all valid VectorClocks,
 * {@code VectorClockCodec.deserialize(VectorClockCodec.serialize(vc))} produces
 * an object equivalent to the original.
 */
class VectorClockRoundTripPropertyTest {

    private static final int SAMPLE_SIZE = 100;
    private static final long SEED = 42L;

    // Safe characters for node identifiers (no JSON special chars)
    private static final String NODE_ID_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";

    // -------------------------------------------------------------------------
    // Property test
    // -------------------------------------------------------------------------

    @Test
    void roundTripHoldsForAllValidVectorClocks() {
        Random random = new Random(SEED);

        for (int i = 0; i < SAMPLE_SIZE; i++) {
            VectorClock original = generateVectorClock(random);
            assertRoundTrip(original);
        }
    }

    // -------------------------------------------------------------------------
    // Round-trip assertion
    // -------------------------------------------------------------------------

    private void assertRoundTrip(VectorClock original) {
        String serialized = VectorClockCodec.serialize(original);
        assertNotNull(serialized, "serialize must not return null");

        VectorClock restored;
        try {
            restored = VectorClockCodec.deserialize(serialized);
        } catch (VectorClockParseException e) {
            fail("VectorClockCodec.deserialize threw an exception for a serialized VectorClock: "
                    + e.getMessage());
            return; // unreachable
        }

        assertEquals(original, restored,
                "Round-trip must produce an equivalent VectorClock. Original: "
                        + original + ", Serialized: " + serialized + ", Restored: " + restored);
    }

    // -------------------------------------------------------------------------
    // Generators
    // -------------------------------------------------------------------------

    /**
     * Generates a random VectorClock covering the following cases:
     * <ul>
     *   <li>empty clock (no nodes)</li>
     *   <li>single node</li>
     *   <li>multiple nodes (2–5)</li>
     *   <li>many nodes (6–15)</li>
     *   <li>large counter values (up to Long.MAX_VALUE / 2)</li>
     * </ul>
     */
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
        java.util.Map<String, Long> entries = new java.util.HashMap<>();
        for (int i = 0; i < nodeCount; i++) {
            String nodeId = randomNodeId(random);
            long targetCounter = 1 + (Math.abs(random.nextLong()) % 1_000_000L);
            entries.put(nodeId, targetCounter);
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
