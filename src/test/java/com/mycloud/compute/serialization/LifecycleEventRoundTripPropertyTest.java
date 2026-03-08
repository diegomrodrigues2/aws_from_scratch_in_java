package com.mycloud.compute.serialization;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property-based test for LifecycleEvent round-trip serialization.
 *
 * <p><b>Validates: Requirement 2.13</b>
 *
 * <p>Property 2: Round-trip consistency — serializing and parsing a LifecycleEvent
 * produces an object equivalent to the original.
 */
class LifecycleEventRoundTripPropertyTest {

    private static final int SAMPLE_SIZE = 500;
    private static final long SEED = 42L;

    private static final String CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";
    private static final InstanceState[] STATES = InstanceState.values();

    private final LifecycleEventSerializer serializer = new LifecycleEventSerializer();
    private final LifecycleEventParser parser = new LifecycleEventParser();

    @Test
    void roundTripHoldsForAllValidLifecycleEvents() {
        Random random = new Random(SEED);
        for (int i = 0; i < SAMPLE_SIZE; i++) {
            LifecycleEvent original = generateLifecycleEvent(random);
            String json = serializer.serialize(original);
            LifecycleEvent parsed = parser.parse(json);
            assertEquals(original, parsed, "Round-trip failed for LifecycleEvent: " + json);
        }
    }

    private LifecycleEvent generateLifecycleEvent(Random random) {
        return new LifecycleEvent(
                randomString(random, 16),
                randomString(random, 12),
                STATES[random.nextInt(STATES.length)],
                STATES[random.nextInt(STATES.length)],
                Math.abs(random.nextLong()),
                randomString(random, 30)
        );
    }

    private String randomString(Random random, int maxLen) {
        int len = 1 + random.nextInt(maxLen);
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(CHARS.charAt(random.nextInt(CHARS.length())));
        }
        return sb.toString();
    }
}
