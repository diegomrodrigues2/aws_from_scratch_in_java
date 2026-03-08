package com.mycloud.web.json;

import net.jqwik.api.*;
import net.jqwik.api.constraints.Size;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Property-based tests for JSON round-trip correctness.
 *
 * <p><b>Property 1: Round-trip de serialização JSON (Map)</b><br>
 * For any {@code Map<String, Object>} containing supported types (String, Long, Double,
 * Boolean, null, nested List, nested Map), serializing via {@link JsonSerializer#serialize}
 * and parsing back via {@link JsonParser#parseObject} must produce an equivalent Map.
 *
 * <p><b>Validates: Requirements 2.3, 2.4, 2.5, 13.1, 13.2, 13.3, 13.5, 13.6, 13.8</b>
 */
class JsonRoundTripPropertyTest {

    private final JsonSerializer serializer = new JsonSerializer();
    private final JsonParser parser = new JsonParser();

    // -------------------------------------------------------------------------
    // Property 1: Round-trip de serialização JSON (Map)
    // Validates: Requirements 2.3, 2.4, 2.5, 13.1, 13.2, 13.3, 13.5, 13.6, 13.8
    // -------------------------------------------------------------------------

    @Property
    void flatMapRoundTrip(@ForAll("flatMaps") Map<String, Object> original) {
        String json = serializer.serialize(original);
        Map<String, Object> parsed = parser.parseObject(json);
        assertMapsEquivalent(original, parsed);
    }

    @Property
    void nestedMapRoundTrip(@ForAll("nestedMaps") Map<String, Object> original) {
        String json = serializer.serialize(original);
        Map<String, Object> parsed = parser.parseObject(json);
        assertMapsEquivalent(original, parsed);
    }

    @Property
    void emptyMapRoundTrip(@ForAll("emptyMaps") Map<String, Object> original) {
        String json = serializer.serialize(original);
        Map<String, Object> parsed = parser.parseObject(json);
        assertMapsEquivalent(original, parsed);
    }

    // -------------------------------------------------------------------------
    // Arbitrary providers
    // -------------------------------------------------------------------------

    /** Generates flat maps with String keys and scalar values (String, Long, Double, Boolean, null). */
    @Provide
    Arbitrary<Map<String, Object>> flatMaps() {
        return Arbitraries.maps(jsonKey(), scalarValue()).ofMaxSize(10)
                .map(LinkedHashMap::new);
    }

    /** Generates maps that may contain nested Lists and Maps as values. */
    @Provide
    Arbitrary<Map<String, Object>> nestedMaps() {
        return Arbitraries.maps(jsonKey(), nestedValue()).ofMaxSize(8)
                .map(LinkedHashMap::new);
    }

    /** Generates empty maps. */
    @Provide
    Arbitrary<Map<String, Object>> emptyMaps() {
        return Arbitraries.just(new LinkedHashMap<>());
    }

    // -------------------------------------------------------------------------
    // Value generators
    // -------------------------------------------------------------------------

    /** JSON-safe string keys: non-empty, no control characters. */
    private Arbitrary<String> jsonKey() {
        return Arbitraries.strings()
                .withCharRange('a', 'z')
                .ofMinLength(1)
                .ofMaxLength(12);
    }

    /** Scalar JSON values: String, Long, Double, Boolean, or null. */
    private Arbitrary<Object> scalarValue() {
        Arbitrary<Object> strings = jsonSafeString().map(s -> (Object) s);
        Arbitrary<Object> longs = Arbitraries.longs().map(l -> (Object) l);
        Arbitrary<Object> doubles = finiteDouble().map(d -> (Object) d);
        Arbitrary<Object> booleans = Arbitraries.of(Boolean.TRUE, Boolean.FALSE)
                .map(b -> (Object) b);
        Arbitrary<Object> nulls = Arbitraries.just(null);
        return Arbitraries.oneOf(strings, longs, doubles, booleans, nulls);
    }

    /**
     * Nested value: scalar OR a small List of scalars OR a small flat Map.
     * Kept shallow to avoid exponential blowup.
     */
    private Arbitrary<Object> nestedValue() {
        Arbitrary<Object> scalar = scalarValue();
        Arbitrary<Object> list = scalarValue().list().ofMaxSize(5)
                .map(l -> (Object) new ArrayList<>(l));
        Arbitrary<Object> map = Arbitraries.maps(jsonKey(), scalarValue()).ofMaxSize(4)
                .map(m -> (Object) new LinkedHashMap<>(m));
        return Arbitraries.oneOf(scalar, list, map);
    }

    /** Strings safe for JSON round-trip: printable ASCII, no control characters. */
    private Arbitrary<String> jsonSafeString() {
        // Include common special chars that require escaping to exercise the serializer
        return Arbitraries.strings()
                .withChars("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 !#$%&'()*+,-./:;<=>?@[]^_`{|}~\"\\")
                .ofMaxLength(30);
    }

    /** Finite doubles only (no NaN / Infinity, which are not valid JSON). */
    private Arbitrary<Double> finiteDouble() {
        return Arbitraries.doubles()
                .between(-1e14, 1e14)
                .filter(d -> !d.isNaN() && !d.isInfinite());
    }

    // -------------------------------------------------------------------------
    // Equivalence assertion
    // -------------------------------------------------------------------------

    /**
     * Recursively asserts that two maps are equivalent after a JSON round-trip.
     * Handles the Long/Double numeric type coercions applied by JsonSerializer.
     */
    @SuppressWarnings("unchecked")
    private void assertMapsEquivalent(Map<String, Object> expected, Map<String, Object> actual) {
        if (expected.size() != actual.size()) {
            throw new AssertionError(
                    "Map size mismatch: expected " + expected.size() + " but got " + actual.size()
                    + "\n  expected: " + expected
                    + "\n  actual:   " + actual);
        }
        for (Map.Entry<String, Object> entry : expected.entrySet()) {
            String key = entry.getKey();
            if (!actual.containsKey(key)) {
                throw new AssertionError("Missing key after round-trip: '" + key + "'");
            }
            assertValuesEquivalent(key, entry.getValue(), actual.get(key));
        }
    }

    @SuppressWarnings("unchecked")
    private void assertValuesEquivalent(String path, Object expected, Object actual) {
        if (expected == null) {
            if (actual != null) {
                throw new AssertionError("Expected null at '" + path + "' but got: " + actual);
            }
            return;
        }

        if (expected instanceof Map<?, ?> expectedMap) {
            if (!(actual instanceof Map<?, ?>)) {
                throw new AssertionError("Expected Map at '" + path + "' but got: " + typeName(actual));
            }
            assertMapsEquivalent((Map<String, Object>) expectedMap, (Map<String, Object>) actual);
            return;
        }

        if (expected instanceof List<?> expectedList) {
            if (!(actual instanceof List<?>)) {
                throw new AssertionError("Expected List at '" + path + "' but got: " + typeName(actual));
            }
            assertListsEquivalent(path, (List<Object>) expectedList, (List<Object>) actual);
            return;
        }

        if (expected instanceof Double expectedDouble) {
            // JsonSerializer serializes whole doubles as "X.0", which parses back as Double
            if (!(actual instanceof Double)) {
                throw new AssertionError(
                        "Expected Double at '" + path + "' but got " + typeName(actual) + ": " + actual);
            }
            double exp = expectedDouble;
            double act = (Double) actual;
            if (Double.compare(exp, act) != 0) {
                throw new AssertionError(
                        "Double mismatch at '" + path + "': expected " + exp + " but got " + act);
            }
            return;
        }

        if (expected instanceof Long expectedLong) {
            // Integers serialize as plain numbers and parse back as Long
            if (!(actual instanceof Long)) {
                throw new AssertionError(
                        "Expected Long at '" + path + "' but got " + typeName(actual) + ": " + actual);
            }
            if (!expectedLong.equals(actual)) {
                throw new AssertionError(
                        "Long mismatch at '" + path + "': expected " + expectedLong + " but got " + actual);
            }
            return;
        }

        if (!expected.equals(actual)) {
            throw new AssertionError(
                    "Value mismatch at '" + path + "': expected <" + expected + "> ("
                    + typeName(expected) + ") but got <" + actual + "> (" + typeName(actual) + ")");
        }
    }

    private void assertListsEquivalent(String path, List<Object> expected, List<Object> actual) {
        if (expected.size() != actual.size()) {
            throw new AssertionError(
                    "List size mismatch at '" + path + "': expected " + expected.size()
                    + " but got " + actual.size());
        }
        for (int i = 0; i < expected.size(); i++) {
            assertValuesEquivalent(path + "[" + i + "]", expected.get(i), actual.get(i));
        }
    }

    private String typeName(Object obj) {
        return obj == null ? "null" : obj.getClass().getSimpleName();
    }
}
