package com.mycloud.distributed.clock;

import java.util.HashMap;
import java.util.Map;

/**
 * Serializes and deserializes {@link VectorClock} objects to/from JSON using pure Java.
 *
 * <p>JSON format — a flat object mapping node identifiers to their logical counters:
 * <pre>
 * {"node-a": 3, "node-b": 1, "node-c": 7}
 * </pre>
 *
 * <p>Serialization (Req 10.7): produces a valid JSON object with string keys and numeric values.
 * Deserialization (Req 10.8): parses a JSON object into a {@link VectorClock}; throws
 * {@link VectorClockParseException} with position and nature of the error for invalid input.
 */
public final class VectorClockCodec {

    private VectorClockCodec() {}

    // -------------------------------------------------------------------------
    // Serialization (Req 10.7)
    // -------------------------------------------------------------------------

    /**
     * Serializes a {@link VectorClock} to a JSON string.
     *
     * @param clock the vector clock to serialize; must not be null
     * @return a valid JSON object string mapping nodeId → counter
     */
    public static String serialize(VectorClock clock) {
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, Long> entry : clock.getClock().entrySet()) {
            if (!first) sb.append(',');
            appendJsonString(sb, entry.getKey());
            sb.append(':');
            sb.append(entry.getValue());
            first = false;
        }
        sb.append('}');
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Deserialization (Req 10.8)
    // -------------------------------------------------------------------------

    /**
     * Deserializes a JSON string into a {@link VectorClock}.
     *
     * @param json the JSON string to parse; must not be null
     * @return the parsed VectorClock
     * @throws VectorClockParseException if the JSON is syntactically invalid or structurally
     *                                   incorrect, with position and nature of the error
     */
    public static VectorClock deserialize(String json) throws VectorClockParseException {
        if (json == null) {
            throw new VectorClockParseException("JSON input must not be null", 0, "null input");
        }
        return new JsonParser(json).parseVectorClock();
    }

    // -------------------------------------------------------------------------
    // JSON builder helpers
    // -------------------------------------------------------------------------

    private static void appendJsonString(StringBuilder sb, String value) {
        sb.append('"');
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"'  -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default   -> sb.append(c);
            }
        }
        sb.append('"');
    }

    // -------------------------------------------------------------------------
    // Hand-rolled JSON parser
    // -------------------------------------------------------------------------

    /**
     * Minimal recursive-descent JSON parser scoped to the VectorClock object model.
     * Tracks position for descriptive error messages.
     */
    private static final class JsonParser {

        private final String input;
        private int pos;

        JsonParser(String input) {
            this.input = input;
            this.pos = 0;
        }

        VectorClock parseVectorClock() throws VectorClockParseException {
            skipWhitespace();
            expectChar('{');
            Map<String, Long> entries = new HashMap<>();

            skipWhitespace();
            while (peek() != '}') {
                String nodeId = parseString();
                skipWhitespace();
                expectChar(':');
                skipWhitespace();
                long counter = parseLong();

                entries.put(nodeId, counter);

                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar('}');

            return VectorClock.fromMap(entries);
        }

        // -------------------------------------------------------------------------
        // Low-level JSON primitives
        // -------------------------------------------------------------------------

        private String parseString() throws VectorClockParseException {
            skipWhitespace();
            int startPos = pos;
            expectChar('"');
            StringBuilder sb = new StringBuilder();
            while (pos < input.length() && input.charAt(pos) != '"') {
                char c = input.charAt(pos);
                if (c == '\\') {
                    pos++;
                    if (pos >= input.length()) {
                        throw new VectorClockParseException(
                                "Unexpected end of input inside string escape at position " + pos,
                                pos, "unterminated string escape");
                    }
                    sb.append(unescape(input.charAt(pos)));
                } else {
                    sb.append(c);
                }
                pos++;
            }
            if (pos >= input.length()) {
                throw new VectorClockParseException(
                        "Unterminated string starting at position " + startPos,
                        startPos, "unterminated string literal");
            }
            expectChar('"');
            return sb.toString();
        }

        private char unescape(char escaped) throws VectorClockParseException {
            return switch (escaped) {
                case '"'  -> '"';
                case '\\' -> '\\';
                case '/'  -> '/';
                case 'n'  -> '\n';
                case 'r'  -> '\r';
                case 't'  -> '\t';
                case 'b'  -> '\b';
                case 'f'  -> '\f';
                default   -> throw new VectorClockParseException(
                        String.format("Unknown escape sequence '\\%c' at position %d", escaped, pos),
                        pos, "unknown escape sequence");
            };
        }

        private long parseLong() throws VectorClockParseException {
            skipWhitespace();
            int startPos = pos;
            boolean negative = false;
            if (pos < input.length() && input.charAt(pos) == '-') {
                negative = true;
                pos++;
            }
            if (pos >= input.length() || !Character.isDigit(input.charAt(pos))) {
                throw new VectorClockParseException(
                        "Expected numeric counter at position " + startPos,
                        startPos, "expected numeric value");
            }
            long value = 0;
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) {
                value = value * 10 + (input.charAt(pos) - '0');
                pos++;
            }
            return negative ? -value : value;
        }

        private void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        private char peek() throws VectorClockParseException {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new VectorClockParseException(
                        "Unexpected end of input at position " + pos,
                        pos, "unexpected end of input");
            }
            return input.charAt(pos);
        }

        private void advance() {
            pos++;
        }

        private void expectChar(char expected) throws VectorClockParseException {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new VectorClockParseException(
                        String.format("Expected '%c' but reached end of input at position %d", expected, pos),
                        pos, "expected '" + expected + "' but reached end of input");
            }
            char actual = input.charAt(pos);
            if (actual != expected) {
                throw new VectorClockParseException(
                        String.format("Expected '%c' but found '%c' at position %d", expected, actual, pos),
                        pos, "expected '" + expected + "' but found '" + actual + "'");
            }
            pos++;
        }
    }
}
