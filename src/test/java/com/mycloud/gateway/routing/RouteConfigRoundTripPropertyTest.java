package com.mycloud.gateway.routing;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Property-based test for the RouteConfig round-trip property.
 *
 * <p><b>Validates: Requirement 8.12</b>
 *
 * <p>Property 4: Round-trip RouteConfig — for all valid route tables,
 * {@code RouteConfigCodec.deserialize(RouteConfigCodec.serialize(routes))} produces
 * a table equivalent to the original.
 */
class RouteConfigRoundTripPropertyTest {

    private static final int SAMPLE_SIZE = 500;
    private static final long SEED = 17L;

    // Safe characters for path/method/service/version/header strings (no JSON special chars)
    private static final String SAFE_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._/";

    // Safe characters for header keys/values (subset — no JSON special chars)
    private static final String HEADER_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";

    // -------------------------------------------------------------------------
    // Property test
    // -------------------------------------------------------------------------

    @Test
    void roundTripHoldsForAllValidRouteTables() {
        Random random = new Random(SEED);

        for (int i = 0; i < SAMPLE_SIZE; i++) {
            List<RouteConfig> original = generateRouteTable(random);
            assertRoundTrip(original);
        }
    }

    // -------------------------------------------------------------------------
    // Round-trip assertion
    // -------------------------------------------------------------------------

    private void assertRoundTrip(List<RouteConfig> original) {
        String serialized = RouteConfigCodec.serialize(original);
        assertNotNull(serialized, "serialize must not return null");

        List<RouteConfig> restored;
        try {
            restored = RouteConfigCodec.deserialize(serialized);
        } catch (RouteConfigParseException e) {
            fail("RouteConfigCodec.deserialize threw an exception for a serialized route table: "
                    + e.getMessage());
            return; // unreachable
        }

        assertRouteTablesEquivalent(original, restored);
    }

    private void assertRouteTablesEquivalent(List<RouteConfig> expected, List<RouteConfig> actual) {
        assertEquals(expected.size(), actual.size(), "Route table size must match");
        for (int i = 0; i < expected.size(); i++) {
            assertRoutesEquivalent(expected.get(i), actual.get(i), i);
        }
    }

    private void assertRoutesEquivalent(RouteConfig expected, RouteConfig actual, int index) {
        String ctx = "route[" + index + "]";
        assertEquals(expected.path(), actual.path(), ctx + ".path must match");
        assertEquals(expected.method(), actual.method(), ctx + ".method must match");
        assertEquals(expected.targetService(), actual.targetService(), ctx + ".targetService must match");
        assertEquals(expected.version(), actual.version(), ctx + ".version must match");
        assertEquals(expected.headers(), actual.headers(), ctx + ".headers must match");
    }

    // -------------------------------------------------------------------------
    // Generators
    // -------------------------------------------------------------------------

    private List<RouteConfig> generateRouteTable(Random random) {
        int routeCount = random.nextInt(5); // 0–4 routes
        List<RouteConfig> routes = new ArrayList<>(routeCount);
        for (int i = 0; i < routeCount; i++) {
            routes.add(generateRouteConfig(random));
        }
        return routes;
    }

    private RouteConfig generateRouteConfig(Random random) {
        String path = "/" + randomString(random, SAFE_CHARS, 1, 20);
        String method = randomHttpMethod(random);
        String targetService = randomString(random, SAFE_CHARS, 1, 20);
        String version = random.nextBoolean() ? null : randomString(random, SAFE_CHARS, 1, 8);
        Map<String, String> headers = generateHeaders(random);
        return new RouteConfig(path, method, targetService, version, headers);
    }

    private Map<String, String> generateHeaders(Random random) {
        int count = random.nextInt(4); // 0–3 headers
        Map<String, String> headers = new HashMap<>();
        while (headers.size() < count) {
            String key = "X-" + randomString(random, HEADER_CHARS, 1, 16);
            String value = randomString(random, HEADER_CHARS, 1, 20);
            headers.put(key, value);
        }
        return headers;
    }

    private String randomHttpMethod(Random random) {
        String[] methods = {"GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS"};
        return methods[random.nextInt(methods.length)];
    }

    private String randomString(Random random, String alphabet, int minLen, int maxLen) {
        int length = minLen + random.nextInt(maxLen - minLen + 1);
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return sb.toString();
    }
}
