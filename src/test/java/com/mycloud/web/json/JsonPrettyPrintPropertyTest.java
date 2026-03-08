package com.mycloud.web.json;

import net.jqwik.api.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property-based tests verifying that pretty-print and compact serialization are
 * semantically equivalent and that each mode has the expected formatting.
 *
 * <p><b>Property 5: Pretty-print vs compacto são semanticamente equivalentes</b><br>
 * For any serializable object, {@link JsonSerializer#serialize} and
 * {@link JsonSerializer#serializePretty} must produce JSON that, when parsed by
 * {@link JsonParser}, yields equivalent structures.
 *
 * <p><b>Validates: Requirements 13.10</b>
 */
class JsonPrettyPrintPropertyTest {

    private final JsonSerializer serializer = new JsonSerializer();
    private final JsonParser parser = new JsonParser();

    // -------------------------------------------------------------------------
    // Property 5: Pretty-print vs compacto são semanticamente equivalentes
    // Validates: Requirements 13.10
    // -------------------------------------------------------------------------

    @Property
    void flatMapPrettyAndCompactAreEquivalent(@ForAll("flatMaps") Map<String, Object> original) {
        String compact = serializer.serialize(original);
        String pretty  = serializer.serializePretty(original);

        Map<String, Object> parsedCompact = parser.parseObject(compact);
        Map<String, Object> parsedPretty  = parser.parseObject(pretty);

        assertEquals(parsedCompact, parsedPretty,
                "Compact and pretty-print must parse to equivalent structures.\n"
                + "  compact: " + compact + "\n  pretty:  " + pretty);
    }

    @Property
    void nestedMapPrettyAndCompactAreEquivalent(@ForAll("nestedMaps") Map<String, Object> original) {
        String compact = serializer.serialize(original);
        String pretty  = serializer.serializePretty(original);

        Map<String, Object> parsedCompact = parser.parseObject(compact);
        Map<String, Object> parsedPretty  = parser.parseObject(pretty);

        assertEquals(parsedCompact, parsedPretty,
                "Compact and pretty-print must parse to equivalent structures.");
    }

    // -------------------------------------------------------------------------
    // Formatting assertions
    // -------------------------------------------------------------------------

    @Property
    void prettyPrintContainsNewlines(@ForAll("nonEmptyFlatMaps") Map<String, Object> original) {
        String pretty = serializer.serializePretty(original);
        assertTrue(pretty.contains("\n"),
                "Pretty-print output must contain newlines for non-empty maps: " + pretty);
    }

    @Property
    void prettyPrintContainsSpaces(@ForAll("nonEmptyFlatMaps") Map<String, Object> original) {
        String pretty = serializer.serializePretty(original);
        assertTrue(pretty.contains(" "),
                "Pretty-print output must contain spaces for non-empty maps: " + pretty);
    }

    @Property
    void compactOutputHasNoLeadingOrTrailingWhitespace(@ForAll("flatMaps") Map<String, Object> original) {
        String compact = serializer.serialize(original);
        assertEquals(compact, compact.strip(),
                "Compact output must not have leading or trailing whitespace: <" + compact + ">");
    }

    @Property
    void compactOutputHasNoNewlines(@ForAll("flatMaps") Map<String, Object> original) {
        String compact = serializer.serialize(original);
        assertFalse(compact.contains("\n"),
                "Compact output must not contain newlines: " + compact);
    }

    // -------------------------------------------------------------------------
    // Arbitrary providers (reused from JsonRoundTripPropertyTest pattern)
    // -------------------------------------------------------------------------

    @Provide
    Arbitrary<Map<String, Object>> flatMaps() {
        return Arbitraries.maps(jsonKey(), scalarValue()).ofMaxSize(8)
                .map(LinkedHashMap::new);
    }

    @Provide
    Arbitrary<Map<String, Object>> nonEmptyFlatMaps() {
        return Arbitraries.maps(jsonKey(), scalarValue()).ofMinSize(1).ofMaxSize(8)
                .map(LinkedHashMap::new);
    }

    @Provide
    Arbitrary<Map<String, Object>> nestedMaps() {
        return Arbitraries.maps(jsonKey(), nestedValue()).ofMaxSize(6)
                .map(LinkedHashMap::new);
    }

    // -------------------------------------------------------------------------
    // Value generators
    // -------------------------------------------------------------------------

    private Arbitrary<String> jsonKey() {
        return Arbitraries.strings()
                .withCharRange('a', 'z')
                .ofMinLength(1)
                .ofMaxLength(10);
    }

    private Arbitrary<Object> scalarValue() {
        Arbitrary<Object> strings  = jsonSafeString().map(s -> (Object) s);
        Arbitrary<Object> longs    = Arbitraries.longs().map(l -> (Object) l);
        Arbitrary<Object> doubles  = finiteDouble().map(d -> (Object) d);
        Arbitrary<Object> booleans = Arbitraries.of(Boolean.TRUE, Boolean.FALSE).map(b -> (Object) b);
        Arbitrary<Object> nulls    = Arbitraries.just(null);
        return Arbitraries.oneOf(strings, longs, doubles, booleans, nulls);
    }

    private Arbitrary<Object> nestedValue() {
        Arbitrary<Object> scalar = scalarValue();
        Arbitrary<Object> list   = scalarValue().list().ofMaxSize(4)
                .map(l -> (Object) new ArrayList<>(l));
        Arbitrary<Object> map    = Arbitraries.maps(jsonKey(), scalarValue()).ofMaxSize(3)
                .map(m -> (Object) new LinkedHashMap<>(m));
        return Arbitraries.oneOf(scalar, list, map);
    }

    private Arbitrary<String> jsonSafeString() {
        return Arbitraries.strings()
                .withChars("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 !#$%&'()*+,-./:;<=>?@[]^_`{|}~\"\\")
                .ofMaxLength(20);
    }

    private Arbitrary<Double> finiteDouble() {
        return Arbitraries.doubles()
                .between(-1e14, 1e14)
                .filter(d -> !d.isNaN() && !d.isInfinite());
    }
}
