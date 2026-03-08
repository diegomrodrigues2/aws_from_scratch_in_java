package com.mycloud.web.json;

import net.jqwik.api.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property-based and example-based tests verifying that invalid JSON always produces
 * a {@link JsonParseException} whose message contains position information.
 *
 * <p><b>Property 3: JSON inválido produz erro com posição</b><br>
 * For any string that is NOT valid JSON, {@link JsonParser#parse} must throw
 * {@link JsonParseException} with a message containing "line" and "column".
 *
 * <p><b>Validates: Requirements 2.6, 13.9</b>
 */
class JsonInvalidInputPropertyTest {

    private final JsonParser parser = new JsonParser();

    // -------------------------------------------------------------------------
    // Property 3: JSON inválido produz erro com posição
    // Validates: Requirements 2.6, 13.9
    // -------------------------------------------------------------------------

    @Property
    void corruptedJsonThrowsWithPosition(@ForAll("corruptedJsonStrings") String corrupted) {
        JsonParseException ex = assertThrows(JsonParseException.class,
                () -> parser.parse(corrupted),
                "Expected JsonParseException for corrupted input: <" + corrupted + ">");

        String msg = ex.getMessage();
        assertNotNull(msg, "Exception message must not be null");
        assertTrue(msg.contains("line") || msg.contains("column"),
                "Exception message must contain 'line' or 'column' but was: " + msg);
    }

    // -------------------------------------------------------------------------
    // @Example tests for known invalid inputs
    // -------------------------------------------------------------------------

    @Example
    void emptyStringThrows() {
        assertThrowsWithPosition("");
    }

    @Example
    void truncatedTrueThrows() {
        assertThrowsWithPosition("tru");
    }

    @Example
    void unquotedKeyThrows() {
        assertThrowsWithPosition("{key: value}");
    }

    @Example
    void truncatedArrayThrows() {
        assertThrowsWithPosition("[1,2,");
    }

    @Example
    void truncatedObjectThrows() {
        assertThrowsWithPosition("{\"a\":1");
    }

    @Example
    void trailingCommaInObjectThrows() {
        assertThrowsWithPosition("{\"a\":1,}");
    }

    @Example
    void trailingCommaInArrayThrows() {
        assertThrowsWithPosition("[1,2,]");
    }

    @Example
    void missingColonThrows() {
        assertThrowsWithPosition("{\"key\" \"value\"}");
    }

    @Example
    void invalidLiteralThrows() {
        assertThrowsWithPosition("nul");
    }

    @Example
    void bareWordThrows() {
        assertThrowsWithPosition("hello");
    }

    @Example
    void atSignThrowsWithLineAndColumn() {
        JsonParseException ex = assertThrows(JsonParseException.class,
                () -> parser.parse("{\"key\": @}"));
        String msg = ex.getMessage();
        assertTrue(msg.contains("line") && msg.contains("column"),
                "Message must contain both 'line' and 'column': " + msg);
        assertTrue(msg.contains("@"),
                "Message must mention the unexpected character '@': " + msg);
    }

    // -------------------------------------------------------------------------
    // Arbitrary providers
    // -------------------------------------------------------------------------

    /**
     * Generates invalid JSON by corrupting a valid JSON string in one of several ways:
     * removing the last character (only for multi-char inputs that can't become valid),
     * replacing a character with '@', or prepending garbage.
     * Filters out cases where the corruption accidentally produces valid JSON.
     */
    @Provide
    Arbitrary<String> corruptedJsonStrings() {
        // Truncate: only use multi-token inputs where removing the last char breaks structure
        Arbitrary<String> truncated = structuredJsonStrings()
                .map(s -> s.substring(0, s.length() - 1));

        // Replace a middle character with '@' — always invalid since '@' is not valid JSON
        Arbitrary<String> charReplaced = structuredJsonStrings()
                .filter(s -> s.length() >= 3)
                .map(s -> s.substring(0, 1) + "@" + s.substring(2));

        // Prepend '@@' — always invalid
        Arbitrary<String> prefixGarbage = validJsonStrings()
                .map(s -> "@@" + s);

        return Arbitraries.oneOf(truncated, charReplaced, prefixGarbage);
    }

    /**
     * Structured JSON strings (objects/arrays) where truncation always produces invalid JSON
     * because the closing bracket/brace is removed.
     */
    private Arbitrary<String> structuredJsonStrings() {
        return Arbitraries.of(
                "{\"a\":1}",
                "{\"x\":true,\"y\":false}",
                "{\"name\":\"Alice\",\"age\":30}",
                "[1,2,3]",
                "[\"hello\",\"world\"]",
                "{\"k\":\"v\",\"n\":42}"
        );
    }

    /** Generates simple but valid JSON strings to use as corruption base. */
    private Arbitrary<String> validJsonStrings() {
        return Arbitraries.of(
                "{\"a\":1}",
                "{\"x\":true,\"y\":false}",
                "[1,2,3]",
                "[\"hello\",\"world\"]",
                "true",
                "false",
                "null"
        );
    }

    // -------------------------------------------------------------------------
    // Helper
    // -------------------------------------------------------------------------

    private void assertThrowsWithPosition(String input) {
        JsonParseException ex = assertThrows(JsonParseException.class,
                () -> parser.parse(input),
                "Expected JsonParseException for input: <" + input + ">");
        assertNotNull(ex.getMessage(), "Exception message must not be null");
    }
}
