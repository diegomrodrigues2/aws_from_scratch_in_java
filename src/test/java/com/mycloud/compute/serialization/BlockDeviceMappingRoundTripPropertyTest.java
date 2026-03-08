package com.mycloud.compute.serialization;

import com.mycloud.compute.storage.BlockDeviceMapping;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property-based test for BlockDeviceMapping round-trip serialization.
 *
 * <p><b>Validates: Requirement 6.10</b>
 *
 * <p>Property 4: Round-trip consistency — serializing and parsing a BlockDeviceMapping
 * produces an object equivalent to the original.
 */
class BlockDeviceMappingRoundTripPropertyTest {

    private static final int SAMPLE_SIZE = 500;
    private static final long SEED = 42L;

    private static final String CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";

    private final BlockDeviceMappingSerializer serializer = new BlockDeviceMappingSerializer();
    private final BlockDeviceMappingParser parser = new BlockDeviceMappingParser();

    @Test
    void roundTripHoldsForAllValidBlockDeviceMappings() {
        Random random = new Random(SEED);
        for (int i = 0; i < SAMPLE_SIZE; i++) {
            BlockDeviceMapping original = generateBlockDeviceMapping(random);
            String json = serializer.serialize(original);
            BlockDeviceMapping parsed = parser.parse(json);
            assertEquals(original, parsed, "Round-trip failed for BlockDeviceMapping: " + json);
        }
    }

    private BlockDeviceMapping generateBlockDeviceMapping(Random random) {
        return new BlockDeviceMapping(
                "/dev/sd" + randomString(random, 3),
                random.nextBoolean() ? null : randomString(random, 10),
                random.nextBoolean() ? null : randomString(random, 10),
                1 + random.nextInt(16384),
                randomString(random, 6),
                random.nextBoolean()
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
