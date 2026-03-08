package com.mycloud.compute.serialization;

import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.storage.BlockDeviceMapping;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property-based test for LaunchRequest round-trip serialization.
 *
 * <p><b>Validates: Requirement 1.9</b>
 *
 * <p>Property 1: Round-trip consistency — serializing and parsing a LaunchRequest
 * produces an object equivalent to the original.
 */
class LaunchRequestRoundTripPropertyTest {

    private static final int SAMPLE_SIZE = 500;
    private static final long SEED = 42L;

    private static final String CHARS = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";

    private final LaunchRequestSerializer serializer = new LaunchRequestSerializer();
    private final LaunchRequestParser parser = new LaunchRequestParser();

    @Test
    void roundTripHoldsForAllValidLaunchRequests() {
        Random random = new Random(SEED);
        for (int i = 0; i < SAMPLE_SIZE; i++) {
            LaunchRequest original = generateLaunchRequest(random);
            String json = serializer.serialize(original);
            LaunchRequest parsed = parser.parse(json);
            assertEquals(original, parsed, "Round-trip failed for LaunchRequest: " + json);
        }
    }

    private LaunchRequest generateLaunchRequest(Random random) {
        return new LaunchRequest(
                randomString(random, 8),
                randomString(random, 12),
                randomString(random, 6),
                randomString(random, 16),
                randomString(random, 8),
                randomString(random, 12),
                randomString(random, 10),
                randomStringList(random, 1 + random.nextInt(3)),
                randomBlockDeviceMappings(random, random.nextInt(4)),
                random.nextBoolean() ? null : randomString(random, 20),
                1 + random.nextInt(5),
                1 + random.nextInt(5),
                random.nextBoolean() ? null : randomString(random, 10),
                random.nextBoolean() ? null : randomString(random, 8),
                randomStringMap(random, random.nextInt(4)),
                Math.abs(random.nextLong()),
                randomString(random, 32)
        );
    }

    private List<BlockDeviceMapping> randomBlockDeviceMappings(Random random, int count) {
        List<BlockDeviceMapping> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(new BlockDeviceMapping(
                    "/dev/sd" + (char) ('a' + i),
                    random.nextBoolean() ? null : randomString(random, 10),
                    random.nextBoolean() ? null : randomString(random, 10),
                    1 + random.nextInt(1000),
                    randomString(random, 5),
                    random.nextBoolean()
            ));
        }
        return list;
    }

    private List<String> randomStringList(Random random, int count) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            list.add(randomString(random, 8));
        }
        return list;
    }

    private Map<String, String> randomStringMap(Random random, int count) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) {
            map.put(randomString(random, 6), randomString(random, 10));
        }
        return map;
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
