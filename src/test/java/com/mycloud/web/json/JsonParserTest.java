package com.mycloud.web.json;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link JsonParser}.
 * Covers objects, arrays, strings (with escape sequences), numbers, booleans, null,
 * and error handling for invalid JSON.
 */
class JsonParserTest {

    private final JsonParser parser = new JsonParser();

    // -------------------------------------------------------------------------
    // Objects
    // -------------------------------------------------------------------------

    @Test
    void parsesEmptyObject() {
        Map<String, Object> result = parser.parseObject("{}");
        assertTrue(result.isEmpty());
    }

    @Test
    void parsesSimpleObject() {
        Map<String, Object> result = parser.parseObject("{\"name\":\"Alice\",\"age\":30}");
        assertEquals("Alice", result.get("name"));
        assertEquals(30L, result.get("age"));
    }

    @Test
    void parsesNestedObject() {
        Map<String, Object> result = parser.parseObject("{\"outer\":{\"inner\":true}}");
        @SuppressWarnings("unchecked")
        Map<String, Object> inner = (Map<String, Object>) result.get("outer");
        assertEquals(Boolean.TRUE, inner.get("inner"));
    }

    @Test
    void parsesObjectWithWhitespace() {
        Map<String, Object> result = parser.parseObject("{ \"key\" : \"value\" }");
        assertEquals("value", result.get("key"));
    }

    // -------------------------------------------------------------------------
    // Arrays
    // -------------------------------------------------------------------------

    @Test
    void parsesEmptyArray() {
        List<Object> result = parser.parseArray("[]");
        assertTrue(result.isEmpty());
    }

    @Test
    void parsesSimpleArray() {
        List<Object> result = parser.parseArray("[1, 2, 3]");
        assertEquals(3, result.size());
        assertEquals(1L, result.get(0));
        assertEquals(2L, result.get(1));
        assertEquals(3L, result.get(2));
    }

    @Test
    void parsesMixedArray() {
        List<Object> result = parser.parseArray("[\"hello\", 42, true, null]");
        assertEquals("hello", result.get(0));
        assertEquals(42L, result.get(1));
        assertEquals(Boolean.TRUE, result.get(2));
        assertNull(result.get(3));
    }

    @Test
    void parsesNestedArray() {
        List<Object> result = parser.parseArray("[[1,2],[3,4]]");
        assertEquals(2, result.size());
        @SuppressWarnings("unchecked")
        List<Object> first = (List<Object>) result.get(0);
        assertEquals(1L, first.get(0));
        assertEquals(2L, first.get(1));
    }

    // -------------------------------------------------------------------------
    // Strings and escape sequences
    // -------------------------------------------------------------------------

    @Test
    void parsesPlainString() {
        Object result = parser.parse("\"hello world\"");
        assertEquals("hello world", result);
    }

    @Test
    void parsesEscapedQuote() {
        Object result = parser.parse("\"say \\\"hi\\\"\"");
        assertEquals("say \"hi\"", result);
    }

    @Test
    void parsesEscapedBackslash() {
        Object result = parser.parse("\"path\\\\to\\\\file\"");
        assertEquals("path\\to\\file", result);
    }

    @Test
    void parsesEscapedSlash() {
        Object result = parser.parse("\"a\\/b\"");
        assertEquals("a/b", result);
    }

    @Test
    void parsesEscapedNewline() {
        Object result = parser.parse("\"line1\\nline2\"");
        assertEquals("line1\nline2", result);
    }

    @Test
    void parsesEscapedTab() {
        Object result = parser.parse("\"col1\\tcol2\"");
        assertEquals("col1\tcol2", result);
    }

    @Test
    void parsesEscapedCarriageReturn() {
        Object result = parser.parse("\"a\\rb\"");
        assertEquals("a\rb", result);
    }

    @Test
    void parsesEscapedBackspace() {
        Object result = parser.parse("\"a\\bb\"");
        assertEquals("a\bb", result);
    }

    @Test
    void parsesEscapedFormFeed() {
        Object result = parser.parse("\"a\\fb\"");
        assertEquals("a\fb", result);
    }

    @Test
    void parsesUnicodeEscape() {
        Object result = parser.parse("\"\\u0041\""); // 'A'
        assertEquals("A", result);
    }

    @Test
    void parsesUnicodeEscapeNonAscii() {
        Object result = parser.parse("\"\\u00e9\""); // 'é'
        assertEquals("é", result);
    }

    @Test
    void parsesEmptyString() {
        Object result = parser.parse("\"\"");
        assertEquals("", result);
    }

    // -------------------------------------------------------------------------
    // Numbers
    // -------------------------------------------------------------------------

    @Test
    void parsesPositiveInteger() {
        Object result = parser.parse("42");
        assertEquals(42L, result);
        assertInstanceOf(Long.class, result);
    }

    @Test
    void parsesNegativeInteger() {
        Object result = parser.parse("-7");
        assertEquals(-7L, result);
    }

    @Test
    void parsesZero() {
        Object result = parser.parse("0");
        assertEquals(0L, result);
    }

    @Test
    void parsesDecimalNumber() {
        Object result = parser.parse("3.14");
        assertEquals(3.14, (Double) result, 1e-10);
        assertInstanceOf(Double.class, result);
    }

    @Test
    void parsesNegativeDecimal() {
        Object result = parser.parse("-2.5");
        assertEquals(-2.5, (Double) result, 1e-10);
    }

    @Test
    void parsesExponentNumber() {
        Object result = parser.parse("1e3");
        assertEquals(1000.0, (Double) result, 1e-10);
        assertInstanceOf(Double.class, result);
    }

    @Test
    void parsesExponentWithSign() {
        Object result = parser.parse("1.5E+2");
        assertEquals(150.0, (Double) result, 1e-10);
    }

    @Test
    void parsesNegativeExponent() {
        Object result = parser.parse("1e-2");
        assertEquals(0.01, (Double) result, 1e-10);
    }

    // -------------------------------------------------------------------------
    // Booleans and null
    // -------------------------------------------------------------------------

    @Test
    void parsesTrue() {
        Object result = parser.parse("true");
        assertEquals(Boolean.TRUE, result);
    }

    @Test
    void parsesFalse() {
        Object result = parser.parse("false");
        assertEquals(Boolean.FALSE, result);
    }

    @Test
    void parsesNull() {
        Object result = parser.parse("null");
        assertNull(result);
    }

    // -------------------------------------------------------------------------
    // Whitespace handling
    // -------------------------------------------------------------------------

    @Test
    void parsesJsonWithLeadingAndTrailingWhitespace() {
        Object result = parser.parse("  \n  42  \t  ");
        assertEquals(42L, result);
    }

    // -------------------------------------------------------------------------
    // Convenience methods
    // -------------------------------------------------------------------------

    @Test
    void parseObjectThrowsWhenRootIsNotObject() {
        assertThrows(JsonParseException.class, () -> parser.parseObject("[1,2,3]"));
    }

    @Test
    void parseArrayThrowsWhenRootIsNotArray() {
        assertThrows(JsonParseException.class, () -> parser.parseArray("{\"a\":1}"));
    }

    // -------------------------------------------------------------------------
    // Error handling — invalid JSON
    // -------------------------------------------------------------------------

    @Test
    void throwsOnEmptyInput() {
        assertThrows(JsonParseException.class, () -> parser.parse(""));
    }

    @Test
    void throwsOnNullInput() {
        assertThrows(JsonParseException.class, () -> parser.parse(null));
    }

    @Test
    void throwsOnUnterminatedString() {
        JsonParseException ex = assertThrows(JsonParseException.class,
                () -> parser.parse("\"unterminated"));
        assertTrue(ex.getMessage().contains("line") || ex.getMessage().contains("Unterminated"),
                "Exception message should describe the error: " + ex.getMessage());
    }

    @Test
    void throwsOnMissingColon() {
        JsonParseException ex = assertThrows(JsonParseException.class,
                () -> parser.parse("{\"key\" \"value\"}"));
        assertNotNull(ex.getMessage());
    }

    @Test
    void throwsOnTrailingCommaInObject() {
        assertThrows(JsonParseException.class,
                () -> parser.parse("{\"a\":1,}"));
    }

    @Test
    void throwsOnTrailingCommaInArray() {
        assertThrows(JsonParseException.class,
                () -> parser.parse("[1,2,]"));
    }

    @Test
    void throwsOnInvalidLiteral() {
        assertThrows(JsonParseException.class, () -> parser.parse("tru"));
    }

    @Test
    void throwsOnInvalidEscapeSequence() {
        assertThrows(JsonParseException.class, () -> parser.parse("\"\\x41\""));
    }

    @Test
    void throwsOnIncompleteUnicodeEscape() {
        assertThrows(JsonParseException.class, () -> parser.parse("\"\\u004\""));
    }

    @Test
    void throwsOnTrailingContent() {
        assertThrows(JsonParseException.class, () -> parser.parse("42 extra"));
    }

    @Test
    void errorMessageContainsLineAndColumn() {
        JsonParseException ex = assertThrows(JsonParseException.class,
                () -> parser.parse("{\"key\": @}"));
        String msg = ex.getMessage();
        assertTrue(msg.contains("line") && msg.contains("column"),
                "Error message should contain line and column: " + msg);
    }

    @Test
    void errorMessageContainsUnexpectedCharacter() {
        JsonParseException ex = assertThrows(JsonParseException.class,
                () -> parser.parse("{\"key\": @}"));
        assertTrue(ex.getMessage().contains("@"),
                "Error message should mention the unexpected character: " + ex.getMessage());
    }
}
