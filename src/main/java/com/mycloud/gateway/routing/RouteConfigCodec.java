package com.mycloud.gateway.routing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Serializes and deserializes lists of {@link RouteConfig} to/from JSON using pure Java.
 *
 * <p>JSON format (array of route objects):
 * <pre>
 * [
 *   {
 *     "path": "/v1/users",
 *     "method": "GET",
 *     "targetService": "user-service",
 *     "version": "v1",
 *     "headers": { "X-Custom": "value" }
 *   }
 * ]
 * </pre>
 *
 * <p>The {@code version} and {@code headers} fields are optional.
 * Missing {@code version} deserializes to {@code null}; missing {@code headers}
 * deserializes to an empty map.
 *
 * <p>Requirements: 8.10, 8.11, 8.13
 */
public final class RouteConfigCodec {

    private RouteConfigCodec() {}

    // -------------------------------------------------------------------------
    // Serialization (Requirement 8.11)
    // -------------------------------------------------------------------------

    /**
     * Serializes a list of {@link RouteConfig}s to a JSON array string.
     *
     * @param routes the routes to serialize; must not be null
     * @return a valid JSON array string
     */
    public static String serialize(List<RouteConfig> routes) {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for (int i = 0; i < routes.size(); i++) {
            if (i > 0) sb.append(',');
            serializeRoute(sb, routes.get(i));
        }
        sb.append(']');
        return sb.toString();
    }

    private static void serializeRoute(StringBuilder sb, RouteConfig route) {
        sb.append('{');
        appendStringField(sb, "path", route.path());
        sb.append(',');
        appendStringField(sb, "method", route.method());
        sb.append(',');
        appendStringField(sb, "targetService", route.targetService());
        sb.append(',');
        appendNullableStringField(sb, "version", route.version());
        sb.append(',');
        appendKey(sb, "headers");
        sb.append(':');
        serializeHeaders(sb, route.headers());
        sb.append('}');
    }

    private static void serializeHeaders(StringBuilder sb, Map<String, String> headers) {
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (!first) sb.append(',');
            appendStringField(sb, entry.getKey(), entry.getValue());
            first = false;
        }
        sb.append('}');
    }

    private static void appendStringField(StringBuilder sb, String key, String value) {
        appendKey(sb, key);
        sb.append(':');
        appendJsonString(sb, value);
    }

    private static void appendNullableStringField(StringBuilder sb, String key, String value) {
        appendKey(sb, key);
        sb.append(':');
        if (value == null) {
            sb.append("null");
        } else {
            appendJsonString(sb, value);
        }
    }

    private static void appendKey(StringBuilder sb, String key) {
        appendJsonString(sb, key);
    }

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
    // Deserialization (Requirements 8.10, 8.13)
    // -------------------------------------------------------------------------

    /**
     * Deserializes a JSON array string into a list of {@link RouteConfig}s.
     *
     * @param json the JSON string to parse; must not be null
     * @return the parsed list of route configs
     * @throws RouteConfigParseException if the JSON is invalid or a required field is missing,
     *                                   with the route identifier and field name indicated
     */
    public static List<RouteConfig> deserialize(String json) throws RouteConfigParseException {
        if (json == null) {
            throw new RouteConfigParseException("input", "json", "JSON input must not be null");
        }
        return new JsonParser(json).parseRouteArray();
    }

    // -------------------------------------------------------------------------
    // Hand-rolled JSON parser
    // -------------------------------------------------------------------------

    private static final class JsonParser {

        private final String input;
        private int pos;

        JsonParser(String input) {
            this.input = input;
            this.pos = 0;
        }

        List<RouteConfig> parseRouteArray() throws RouteConfigParseException {
            List<RouteConfig> routes = new ArrayList<>();
            skipWhitespace();
            expectChar('[', "input", "json");
            skipWhitespace();

            int index = 0;
            while (peek("input", "json") != ']') {
                routes.add(parseRoute(index));
                index++;
                skipWhitespace();
                if (peek("input", "json") == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar(']', "input", "json");
            return routes;
        }

        private RouteConfig parseRoute(int index) throws RouteConfigParseException {
            String routeId = "index:" + index;
            expectChar('{', routeId, "route");

            String path = null;
            String method = null;
            String targetService = null;
            String version = null;
            Map<String, String> headers = new HashMap<>();

            skipWhitespace();
            while (peek(routeId, "route") != '}') {
                String key = parseString(routeId, "key");
                skipWhitespace();
                expectChar(':', routeId, key);
                skipWhitespace();

                switch (key) {
                    case "path"          -> path = parseString(routeId, "path");
                    case "method"        -> method = parseString(routeId, "method");
                    case "targetService" -> targetService = parseString(routeId, "targetService");
                    case "version"       -> version = parseNullableString(routeId, "version");
                    case "headers"       -> headers = parseHeaders(routeId);
                    default              -> skipValue(routeId);
                }

                skipWhitespace();
                if (peek(routeId, "route") == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar('}', routeId, "route");

            requireField(path, routeId, "path");
            requireField(method, routeId, "method");
            requireField(targetService, routeId, "targetService");

            // Use the actual path as the route identifier in subsequent errors
            return new RouteConfig(path, method, targetService, version, headers);
        }

        private Map<String, String> parseHeaders(String routeId) throws RouteConfigParseException {
            Map<String, String> headers = new HashMap<>();
            expectChar('{', routeId, "headers");
            skipWhitespace();
            while (peek(routeId, "headers") != '}') {
                String key = parseString(routeId, "headers key");
                skipWhitespace();
                expectChar(':', routeId, key);
                skipWhitespace();
                String value = parseString(routeId, key);
                headers.put(key, value);
                skipWhitespace();
                if (peek(routeId, "headers") == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar('}', routeId, "headers");
            return headers;
        }

        // -------------------------------------------------------------------------
        // Low-level JSON primitives
        // -------------------------------------------------------------------------

        private String parseString(String routeId, String fieldName) throws RouteConfigParseException {
            skipWhitespace();
            int startPos = pos;
            expectChar('"', routeId, fieldName);
            StringBuilder sb = new StringBuilder();
            while (pos < input.length() && input.charAt(pos) != '"') {
                char c = input.charAt(pos);
                if (c == '\\') {
                    pos++;
                    if (pos >= input.length()) {
                        throw new RouteConfigParseException(routeId, fieldName,
                                "unexpected end of input inside string escape at position " + pos);
                    }
                    sb.append(unescape(input.charAt(pos), routeId, fieldName));
                } else {
                    sb.append(c);
                }
                pos++;
            }
            if (pos >= input.length()) {
                throw new RouteConfigParseException(routeId, fieldName,
                        "unterminated string starting at position " + startPos);
            }
            expectChar('"', routeId, fieldName);
            return sb.toString();
        }

        private String parseNullableString(String routeId, String fieldName)
                throws RouteConfigParseException {
            skipWhitespace();
            if (pos < input.length() && input.charAt(pos) == 'n') {
                parseNull(routeId, fieldName);
                return null;
            }
            return parseString(routeId, fieldName);
        }

        private char unescape(char escaped, String routeId, String fieldName)
                throws RouteConfigParseException {
            return switch (escaped) {
                case '"'  -> '"';
                case '\\' -> '\\';
                case '/'  -> '/';
                case 'n'  -> '\n';
                case 'r'  -> '\r';
                case 't'  -> '\t';
                case 'b'  -> '\b';
                case 'f'  -> '\f';
                default   -> throw new RouteConfigParseException(routeId, fieldName,
                        String.format("unknown escape sequence '\\%c' at position %d", escaped, pos));
            };
        }

        private void parseNull(String routeId, String fieldName) throws RouteConfigParseException {
            expectLiteral("null", routeId, fieldName);
        }

        private void expectLiteral(String literal, String routeId, String fieldName)
                throws RouteConfigParseException {
            int startPos = pos;
            if (pos + literal.length() > input.length() || !input.startsWith(literal, pos)) {
                throw new RouteConfigParseException(routeId, fieldName,
                        String.format("expected \"%s\" at position %d", literal, startPos));
            }
            pos += literal.length();
        }

        private void skipValue(String routeId) throws RouteConfigParseException {
            skipWhitespace();
            char c = peek(routeId, "value");
            if (c == '"') {
                parseString(routeId, "value");
            } else if (c == '{') {
                skipObject(routeId);
            } else if (c == '[') {
                skipArray(routeId);
            } else if (c == 'n') {
                parseNull(routeId, "value");
            } else if (c == 't') {
                expectLiteral("true", routeId, "value");
            } else if (c == 'f') {
                expectLiteral("false", routeId, "value");
            } else {
                skipNumber(routeId);
            }
        }

        private void skipObject(String routeId) throws RouteConfigParseException {
            expectChar('{', routeId, "object");
            skipWhitespace();
            while (peek(routeId, "object") != '}') {
                parseString(routeId, "key");
                skipWhitespace();
                expectChar(':', routeId, "object");
                skipWhitespace();
                skipValue(routeId);
                skipWhitespace();
                if (peek(routeId, "object") == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar('}', routeId, "object");
        }

        private void skipArray(String routeId) throws RouteConfigParseException {
            expectChar('[', routeId, "array");
            skipWhitespace();
            while (peek(routeId, "array") != ']') {
                skipValue(routeId);
                skipWhitespace();
                if (peek(routeId, "array") == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar(']', routeId, "array");
        }

        private void skipNumber(String routeId) throws RouteConfigParseException {
            int startPos = pos;
            if (pos < input.length() && input.charAt(pos) == '-') pos++;
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
            if (pos < input.length() && input.charAt(pos) == '.') {
                pos++;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
            }
            if (pos == startPos) {
                throw new RouteConfigParseException(routeId, "value",
                        "unexpected character '" + input.charAt(pos) + "' at position " + pos);
            }
        }

        private void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        private char peek(String routeId, String fieldName) throws RouteConfigParseException {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new RouteConfigParseException(routeId, fieldName,
                        "unexpected end of input at position " + pos);
            }
            return input.charAt(pos);
        }

        private void advance() {
            pos++;
        }

        private void expectChar(char expected, String routeId, String fieldName)
                throws RouteConfigParseException {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new RouteConfigParseException(routeId, fieldName,
                        String.format("expected '%c' but reached end of input at position %d",
                                expected, pos));
            }
            char actual = input.charAt(pos);
            if (actual != expected) {
                throw new RouteConfigParseException(routeId, fieldName,
                        String.format("expected '%c' but found '%c' at position %d",
                                expected, actual, pos));
            }
            pos++;
        }

        private void requireField(String value, String routeId, String fieldName)
                throws RouteConfigParseException {
            if (value == null) {
                throw new RouteConfigParseException(routeId, fieldName,
                        "missing required field \"" + fieldName + "\"");
            }
        }
    }
}
