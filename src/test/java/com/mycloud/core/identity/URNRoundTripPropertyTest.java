package com.mycloud.core.identity;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Property-based test for the URN round-trip property.
 *
 * <p><b>Validates: Requirement 1.9</b>
 *
 * <p>Property 1: Round-trip URN — for all valid URNs,
 * {@code URNCodec.parse(URNCodec.format(urn))} produces an object equivalent to the original.
 */
class URNRoundTripPropertyTest {

    private static final int SAMPLE_SIZE = 1_000;
    private static final long SEED = 42L;

    // Characters that are valid inside a URN segment (no colon, no null)
    private static final String VALID_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~";

    @Test
    void roundTripHoldsForAllValidUrns() {
        Random random = new Random(SEED);

        for (int i = 0; i < SAMPLE_SIZE; i++) {
            URN original = generateValidUrn(random);
            assertRoundTrip(original);
        }
    }

    // --- helpers ---

    private void assertRoundTrip(URN original) {
        String formatted = URNCodec.format(original);
        URN parsed;
        try {
            parsed = URNCodec.parse(formatted);
        } catch (URNParseException e) {
            fail("URNCodec.parse threw an exception for a formatted URN: "
                    + formatted + " — " + e.getMessage());
            return; // unreachable, but keeps the compiler happy
        }
        assertEquals(original, parsed,
                "Round-trip failed for URN: " + formatted);
    }

    private URN generateValidUrn(Random random) {
        return new URN(
                randomSegment(random),
                randomSegment(random),
                randomSegment(random),
                randomSegment(random)
        );
    }

    /** Generates a non-empty string of 1–20 valid URN-segment characters. */
    private String randomSegment(Random random) {
        int length = 1 + random.nextInt(20);
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(VALID_CHARS.charAt(random.nextInt(VALID_CHARS.length())));
        }
        return sb.toString();
    }
}
