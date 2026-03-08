package com.mycloud.web.json;

import net.jqwik.api.*;

import java.util.Map;

/**
 * Property-based tests for JSON escape sequence round-trip correctness.
 *
 * <p><b>Property 2: Round-trip de escape sequences em strings JSON</b><br>
 * For any Java String containing special characters (", \, /, \n, \t, \r, \b, \f,
 * and arbitrary Unicode), serializing via {@link JsonSerializer} and parsing back via
 * {@link JsonParser} must produce the original string.
 *
 * <p><b>Validates: Requirements 13.7</b>
 */
class JsonEscapeSequencePropertyTest {

    private final JsonSerializer serializer = new JsonSerializer();
    private final JsonParser parser = new JsonParser();

    // -------------------------------------------------------------------------
    // Property 2: Round-trip de escape sequences em strings JSON
    // Validates: Requirements 13.7
    // -------------------------------------------------------------------------

    @Property
    void escapeSequenceRoundTrip(@ForAll("stringsWithSpecialChars") String original) {
        // Wrap in a map so we exercise the full serialize/parse path
        Map<String, Object> input = Map.of("value", original);
        String json = serializer.serialize(input);
        Map<String, Object> parsed = parser.parseObject(json);

        String recovered = (String) parsed.get("value");
        if (!original.equals(recovered)) {
            throw new AssertionError(
                    "String round-trip failed.\n  original:  <" + escape(original) + ">"
                    + "\n  recovered: <" + escape(recovered) + ">"
                    + "\n  json:      " + json);
        }
    }

    // -------------------------------------------------------------------------
    // Arbitrary providers
    // -------------------------------------------------------------------------

    /**
     * Generates strings that may contain JSON special characters and arbitrary Unicode.
     * Filters out control characters below 0x20 that are NOT the standard JSON escape chars
     * (\n=0x0A, \t=0x09, \r=0x0D, \b=0x08, \f=0x0C), since bare control chars are
     * rejected by the parser as invalid JSON.
     */
    @Provide
    Arbitrary<String> stringsWithSpecialChars() {
        return Arbitraries.strings()
                .all()
                .ofMaxLength(50)
                .filter(s -> {
                    for (int i = 0; i < s.length(); i++) {
                        char c = s.charAt(i);
                        if (c < 0x20 && c != '\n' && c != '\t' && c != '\r'
                                && c != '\b' && c != '\f') {
                            return false;
                        }
                    }
                    return true;
                });
    }

    // -------------------------------------------------------------------------
    // Helper
    // -------------------------------------------------------------------------

    /** Produces a readable representation of a string for assertion messages. */
    private String escape(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (c < 0x20 || c > 0x7E) {
                sb.append(String.format("\\u%04x", (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
