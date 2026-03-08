package com.mycloud.web.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Recursive descent JSON parser implemented from scratch.
 * Parses JSON strings into Java structures: Map, List, String, Long, Double, Boolean, or null.
 * Tracks line and column positions for descriptive error messages.
 */
public final class JsonParser {

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Parses a JSON string and returns the corresponding Java value.
     *
     * @param json the JSON string to parse
     * @return Map, List, String, Long, Double, Boolean, or null
     * @throws JsonParseException if the JSON is syntactically invalid
     */
    public Object parse(String json) {
        if (json == null) {
            throw new JsonParseException("Input JSON string is null");
        }
        ParserState state = new ParserState(json);
        Object value = parseValue(state);
        skipWhitespace(state);
        if (state.pos < state.input.length()) {
            throw new JsonParseException(
                    unexpectedCharMessage(state, state.input.charAt(state.pos)),
                    state.line, state.col);
        }
        return value;
    }

    /**
     * Convenience method — parses a JSON string and expects the root to be an object.
     *
     * @param json the JSON string to parse
     * @return the parsed object as Map&lt;String, Object&gt;
     * @throws JsonParseException if the JSON is invalid or the root is not an object
     */
    @SuppressWarnings("unchecked")
    public Map<String, Object> parseObject(String json) {
        Object result = parse(json);
        if (!(result instanceof Map)) {
            throw new JsonParseException("Expected JSON object but got: " + typeName(result));
        }
        return (Map<String, Object>) result;
    }

    /**
     * Convenience method — parses a JSON string and expects the root to be an array.
     *
     * @param json the JSON string to parse
     * @return the parsed array as List&lt;Object&gt;
     * @throws JsonParseException if the JSON is invalid or the root is not an array
     */
    @SuppressWarnings("unchecked")
    public List<Object> parseArray(String json) {
        Object result = parse(json);
        if (!(result instanceof List)) {
            throw new JsonParseException("Expected JSON array but got: " + typeName(result));
        }
        return (List<Object>) result;
    }

    // -------------------------------------------------------------------------
    // Internal state
    // -------------------------------------------------------------------------

    /** Mutable parser cursor — holds position, line, and column. */
    private static final class ParserState {
        final String input;
        int pos = 0;
        int line = 1;
        int col = 1;

        ParserState(String input) {
            this.input = input;
        }

        /** Advance one character, updating line/col tracking. */
        void advance() {
            if (pos < input.length()) {
                if (input.charAt(pos) == '\n') {
                    line++;
                    col = 1;
                } else {
                    col++;
                }
                pos++;
            }
        }

        /** Peek at the current character without advancing. */
        char peek() {
            return pos < input.length() ? input.charAt(pos) : '\0';
        }

        boolean hasMore() {
            return pos < input.length();
        }
    }

    // -------------------------------------------------------------------------
    // Core parsing methods
    // -------------------------------------------------------------------------

    private Object parseValue(ParserState s) {
        skipWhitespace(s);
        if (!s.hasMore()) {
            throw new JsonParseException("Unexpected end of input", s.line, s.col);
        }
        char c = s.peek();
        if (c == '{') return parseObject(s);
        if (c == '[') return parseArray(s);
        if (c == '"') return parseString(s);
        if (c == 't' || c == 'f') return parseLiteral(s);
        if (c == 'n') return parseLiteral(s);
        if (c == '-' || Character.isDigit(c)) return parseNumber(s);
        throw new JsonParseException(unexpectedCharMessage(s, c), s.line, s.col);
    }

    private Map<String, Object> parseObject(ParserState s) {
        expect(s, '{');
        Map<String, Object> map = new LinkedHashMap<>();
        skipWhitespace(s);
        if (s.peek() == '}') {
            s.advance();
            return map;
        }
        while (true) {
            skipWhitespace(s);
            if (s.peek() != '"') {
                throw new JsonParseException(
                        unexpectedCharMessage(s, s.peek()) + " (expected string key)",
                        s.line, s.col);
            }
            String key = parseString(s);
            skipWhitespace(s);
            expect(s, ':');
            Object value = parseValue(s);
            map.put(key, value);
            skipWhitespace(s);
            char next = s.peek();
            if (next == '}') {
                s.advance();
                return map;
            }
            if (next != ',') {
                throw new JsonParseException(
                        unexpectedCharMessage(s, next) + " (expected ',' or '}')",
                        s.line, s.col);
            }
            s.advance(); // consume ','
        }
    }

    private List<Object> parseArray(ParserState s) {
        expect(s, '[');
        List<Object> list = new ArrayList<>();
        skipWhitespace(s);
        if (s.peek() == ']') {
            s.advance();
            return list;
        }
        while (true) {
            list.add(parseValue(s));
            skipWhitespace(s);
            char next = s.peek();
            if (next == ']') {
                s.advance();
                return list;
            }
            if (next != ',') {
                throw new JsonParseException(
                        unexpectedCharMessage(s, next) + " (expected ',' or ']')",
                        s.line, s.col);
            }
            s.advance(); // consume ','
        }
    }

    private String parseString(ParserState s) {
        expect(s, '"');
        StringBuilder sb = new StringBuilder();
        while (s.hasMore()) {
            char c = s.peek();
            if (c == '"') {
                s.advance();
                return sb.toString();
            }
            if (c == '\\') {
                s.advance(); // consume '\'
                if (!s.hasMore()) {
                    throw new JsonParseException("Unexpected end of input in string escape", s.line, s.col);
                }
                char esc = s.peek();
                s.advance();
                switch (esc) {
                    case '"':  sb.append('"');  break;
                    case '\\': sb.append('\\'); break;
                    case '/':  sb.append('/');  break;
                    case 'n':  sb.append('\n'); break;
                    case 't':  sb.append('\t'); break;
                    case 'r':  sb.append('\r'); break;
                    case 'b':  sb.append('\b'); break;
                    case 'f':  sb.append('\f'); break;
                    case 'u':  sb.append(parseUnicodeEscape(s)); break;
                    default:
                        throw new JsonParseException(
                                "Invalid escape sequence: \\" + esc, s.line, s.col);
                }
            } else if (c < 0x20) {
                throw new JsonParseException(
                        "Unescaped control character in string: 0x" + Integer.toHexString(c),
                        s.line, s.col);
            } else {
                sb.append(c);
                s.advance();
            }
        }
        throw new JsonParseException("Unterminated string literal", s.line, s.col);
    }

    private char parseUnicodeEscape(ParserState s) {
        StringBuilder hex = new StringBuilder(4);
        for (int i = 0; i < 4; i++) {
            if (!s.hasMore()) {
                throw new JsonParseException("Incomplete \\uXXXX escape sequence", s.line, s.col);
            }
            char h = s.peek();
            if (!isHexDigit(h)) {
                throw new JsonParseException(
                        "Invalid hex digit in \\uXXXX escape: '" + h + "'", s.line, s.col);
            }
            hex.append(h);
            s.advance();
        }
        return (char) Integer.parseInt(hex.toString(), 16);
    }

    private Number parseNumber(ParserState s) {
        int start = s.pos;
        boolean isDecimal = false;

        if (s.peek() == '-') {
            s.advance();
        }
        if (!s.hasMore() || !Character.isDigit(s.peek())) {
            throw new JsonParseException("Invalid number literal", s.line, s.col);
        }
        // Integer part
        if (s.peek() == '0') {
            s.advance();
        } else {
            while (s.hasMore() && Character.isDigit(s.peek())) {
                s.advance();
            }
        }
        // Fractional part
        if (s.hasMore() && s.peek() == '.') {
            isDecimal = true;
            s.advance();
            if (!s.hasMore() || !Character.isDigit(s.peek())) {
                throw new JsonParseException("Expected digit after decimal point", s.line, s.col);
            }
            while (s.hasMore() && Character.isDigit(s.peek())) {
                s.advance();
            }
        }
        // Exponent part
        if (s.hasMore() && (s.peek() == 'e' || s.peek() == 'E')) {
            isDecimal = true;
            s.advance();
            if (s.hasMore() && (s.peek() == '+' || s.peek() == '-')) {
                s.advance();
            }
            if (!s.hasMore() || !Character.isDigit(s.peek())) {
                throw new JsonParseException("Expected digit in exponent", s.line, s.col);
            }
            while (s.hasMore() && Character.isDigit(s.peek())) {
                s.advance();
            }
        }

        String numStr = s.input.substring(start, s.pos);
        try {
            if (isDecimal) {
                return Double.parseDouble(numStr);
            } else {
                return Long.parseLong(numStr);
            }
        } catch (NumberFormatException e) {
            throw new JsonParseException("Invalid number: " + numStr, s.line, s.col);
        }
    }

    private Object parseLiteral(ParserState s) {
        if (matchLiteral(s, "true"))  return Boolean.TRUE;
        if (matchLiteral(s, "false")) return Boolean.FALSE;
        if (matchLiteral(s, "null"))  return null;
        // Build what we actually found for the error message
        int start = s.pos;
        while (s.hasMore() && Character.isLetter(s.peek())) {
            s.advance();
        }
        String found = s.input.substring(start, s.pos);
        throw new JsonParseException(
                "Unexpected literal: '" + found + "'", s.line, s.col);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void skipWhitespace(ParserState s) {
        while (s.hasMore()) {
            char c = s.peek();
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                s.advance();
            } else {
                break;
            }
        }
    }

    private void expect(ParserState s, char expected) {
        if (!s.hasMore() || s.peek() != expected) {
            char found = s.hasMore() ? s.peek() : '\0';
            throw new JsonParseException(
                    "Expected '" + expected + "' but found " + charDescription(found),
                    s.line, s.col);
        }
        s.advance();
    }

    private boolean matchLiteral(ParserState s, String literal) {
        int len = literal.length();
        if (s.pos + len > s.input.length()) return false;
        if (!s.input.startsWith(literal, s.pos)) return false;
        // Ensure the literal is not followed by an identifier character
        int afterPos = s.pos + len;
        if (afterPos < s.input.length()) {
            char after = s.input.charAt(afterPos);
            if (Character.isLetterOrDigit(after) || after == '_') return false;
        }
        for (int i = 0; i < len; i++) s.advance();
        return true;
    }

    private boolean isHexDigit(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }

    private String unexpectedCharMessage(ParserState s, char c) {
        return "Unexpected character " + charDescription(c);
    }

    private String charDescription(char c) {
        if (c == '\0') return "end of input";
        return "'" + c + "' (0x" + Integer.toHexString(c) + ")";
    }

    private String typeName(Object value) {
        if (value == null) return "null";
        return value.getClass().getSimpleName();
    }
}
