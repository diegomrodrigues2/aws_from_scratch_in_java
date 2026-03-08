package com.mycloud.core.policy;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Serializes and deserializes {@link Policy} objects to/from JSON using pure Java.
 *
 * <p>JSON format:
 * <pre>
 * {
 *   "id": "...",
 *   "name": "...",
 *   "statements": [
 *     {
 *       "effect": "ALLOW" | "DENY",
 *       "actions": ["s3:GetObject", ...],
 *       "resources": ["urn:mycloud:...", ...],
 *       "condition": null | { "type": "composite", "operator": "AND" | "OR", "conditions": [...] }
 *     }
 *   ]
 * }
 * </pre>
 *
 * <p>Conditions use a type discriminator field {@code "type"}.
 * Currently the only supported type is {@code "composite"}.
 */
public final class PolicyCodec {

    private PolicyCodec() {}

    // -------------------------------------------------------------------------
    // Serialization
    // -------------------------------------------------------------------------

    /**
     * Serializes a {@link Policy} to a JSON string.
     *
     * @param policy the policy to serialize; must not be null
     * @return a valid JSON string representing the policy
     */
    public static String serialize(Policy policy) {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        appendStringField(sb, "id", policy.getId());
        sb.append(',');
        appendStringField(sb, "name", policy.getName());
        sb.append(',');
        appendKey(sb, "statements");
        sb.append(':');
        serializeStatements(sb, policy.getStatements());
        sb.append('}');
        return sb.toString();
    }

    private static void serializeStatements(StringBuilder sb, List<PolicyStatement> statements) {
        sb.append('[');
        for (int i = 0; i < statements.size(); i++) {
            if (i > 0) sb.append(',');
            serializeStatement(sb, statements.get(i));
        }
        sb.append(']');
    }

    private static void serializeStatement(StringBuilder sb, PolicyStatement stmt) {
        sb.append('{');
        appendStringField(sb, "effect", stmt.getEffect().name());
        sb.append(',');
        appendKey(sb, "actions");
        sb.append(':');
        serializeStringSet(sb, stmt.getActions());
        sb.append(',');
        appendKey(sb, "resources");
        sb.append(':');
        serializeStringSet(sb, stmt.getResources());
        sb.append(',');
        appendKey(sb, "condition");
        sb.append(':');
        serializeCondition(sb, stmt.getCondition());
        sb.append('}');
    }

    private static void serializeStringSet(StringBuilder sb, Set<String> values) {
        sb.append('[');
        boolean first = true;
        for (String value : values) {
            if (!first) sb.append(',');
            appendJsonString(sb, value);
            first = false;
        }
        sb.append(']');
    }

    private static void serializeCondition(StringBuilder sb, PolicyCondition condition) {
        if (condition == null) {
            sb.append("null");
            return;
        }
        if (condition instanceof CompositeCondition composite) {
            serializeCompositeCondition(sb, composite);
        } else {
            // Unknown condition type — serialize as null to avoid data loss silently
            sb.append("null");
        }
    }

    private static void serializeCompositeCondition(StringBuilder sb, CompositeCondition composite) {
        sb.append('{');
        appendStringField(sb, "type", "composite");
        sb.append(',');
        appendStringField(sb, "operator", composite.getOperator().name());
        sb.append(',');
        appendKey(sb, "conditions");
        sb.append(':');
        sb.append('[');
        List<PolicyCondition> children = composite.getConditions();
        for (int i = 0; i < children.size(); i++) {
            if (i > 0) sb.append(',');
            serializeCondition(sb, children.get(i));
        }
        sb.append(']');
        sb.append('}');
    }

    // -------------------------------------------------------------------------
    // Deserialization
    // -------------------------------------------------------------------------

    /**
     * Deserializes a JSON string into a {@link Policy}.
     *
     * @param json the JSON string to parse; must not be null
     * @return the parsed policy
     * @throws PolicyParseException if the JSON is syntactically invalid or structurally incorrect,
     *                              with position and nature of the error
     */
    public static Policy deserialize(String json) throws PolicyParseException {
        if (json == null) {
            throw new PolicyParseException("JSON input must not be null", 0, "null input");
        }
        JsonParser parser = new JsonParser(json);
        return parser.parsePolicy();
    }

    // -------------------------------------------------------------------------
    // JSON builder helpers
    // -------------------------------------------------------------------------

    private static void appendStringField(StringBuilder sb, String key, String value) {
        appendKey(sb, key);
        sb.append(':');
        appendJsonString(sb, value);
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
    // Hand-rolled JSON parser
    // -------------------------------------------------------------------------

    /**
     * Minimal recursive-descent JSON parser scoped to the Policy object model.
     * Tracks position for descriptive error messages (Requirement 2.12).
     */
    private static final class JsonParser {

        private final String input;
        private int pos;

        JsonParser(String input) {
            this.input = input;
            this.pos = 0;
        }

        // --- Policy ---

        Policy parsePolicy() throws PolicyParseException {
            skipWhitespace();
            expectChar('{');
            String id = null;
            String name = null;
            List<PolicyStatement> statements = null;

            skipWhitespace();
            while (peek() != '}') {
                String key = parseString();
                skipWhitespace();
                expectChar(':');
                skipWhitespace();

                switch (key) {
                    case "id"         -> id = parseString();
                    case "name"       -> name = parseString();
                    case "statements" -> statements = parseStatements();
                    default           -> skipValue();
                }

                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar('}');

            requireField(id, "id");
            requireField(name, "name");
            requireField(statements, "statements");

            return new Policy(id, name, statements);
        }

        // --- Statements ---

        private List<PolicyStatement> parseStatements() throws PolicyParseException {
            List<PolicyStatement> list = new ArrayList<>();
            expectChar('[');
            skipWhitespace();
            while (peek() != ']') {
                list.add(parseStatement());
                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar(']');
            return list;
        }

        private PolicyStatement parseStatement() throws PolicyParseException {
            expectChar('{');
            Effect effect = null;
            Set<String> actions = null;
            Set<String> resources = null;
            PolicyCondition condition = null;

            skipWhitespace();
            while (peek() != '}') {
                String key = parseString();
                skipWhitespace();
                expectChar(':');
                skipWhitespace();

                switch (key) {
                    case "effect"    -> effect = parseEffect();
                    case "actions"   -> actions = parseStringSet();
                    case "resources" -> resources = parseStringSet();
                    case "condition" -> condition = parseConditionOrNull();
                    default          -> skipValue();
                }

                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar('}');

            requireField(effect, "effect");
            requireField(actions, "actions");
            requireField(resources, "resources");

            return new PolicyStatement(effect, actions, resources, condition);
        }

        // --- Effect ---

        private Effect parseEffect() throws PolicyParseException {
            int effectPos = pos;
            String value = parseString();
            try {
                return Effect.valueOf(value);
            } catch (IllegalArgumentException e) {
                throw new PolicyParseException(
                        String.format("Invalid effect value \"%s\" at position %d", value, effectPos),
                        effectPos,
                        "effect must be ALLOW or DENY");
            }
        }

        // --- String set ---

        private Set<String> parseStringSet() throws PolicyParseException {
            Set<String> set = new HashSet<>();
            expectChar('[');
            skipWhitespace();
            while (peek() != ']') {
                set.add(parseString());
                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar(']');
            return set;
        }

        // --- Condition ---

        private PolicyCondition parseConditionOrNull() throws PolicyParseException {
            skipWhitespace();
            if (peek() == 'n') {
                parseNull();
                return null;
            }
            return parseCondition();
        }

        private PolicyCondition parseCondition() throws PolicyParseException {
            int condPos = pos;
            expectChar('{');
            String type = null;
            CompositeCondition.Operator operator = null;
            List<PolicyCondition> children = null;

            skipWhitespace();
            while (peek() != '}') {
                String key = parseString();
                skipWhitespace();
                expectChar(':');
                skipWhitespace();

                switch (key) {
                    case "type"       -> type = parseString();
                    case "operator"   -> operator = parseOperator();
                    case "conditions" -> children = parseConditionList();
                    default           -> skipValue();
                }

                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar('}');

            if (!"composite".equals(type)) {
                throw new PolicyParseException(
                        String.format("Unknown condition type \"%s\" at position %d", type, condPos),
                        condPos,
                        "condition type must be \"composite\"");
            }
            requireField(operator, "operator");
            requireField(children, "conditions");

            return new CompositeCondition(operator, children);
        }

        private CompositeCondition.Operator parseOperator() throws PolicyParseException {
            int opPos = pos;
            String value = parseString();
            try {
                return CompositeCondition.Operator.valueOf(value);
            } catch (IllegalArgumentException e) {
                throw new PolicyParseException(
                        String.format("Invalid operator \"%s\" at position %d", value, opPos),
                        opPos,
                        "operator must be AND or OR");
            }
        }

        private List<PolicyCondition> parseConditionList() throws PolicyParseException {
            List<PolicyCondition> list = new ArrayList<>();
            expectChar('[');
            skipWhitespace();
            while (peek() != ']') {
                list.add(parseConditionOrNull());
                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar(']');
            return list;
        }

        // -------------------------------------------------------------------------
        // Low-level JSON primitives
        // -------------------------------------------------------------------------

        private String parseString() throws PolicyParseException {
            skipWhitespace();
            int startPos = pos;
            expectChar('"');
            StringBuilder sb = new StringBuilder();
            while (pos < input.length() && input.charAt(pos) != '"') {
                char c = input.charAt(pos);
                if (c == '\\') {
                    pos++;
                    if (pos >= input.length()) {
                        throw new PolicyParseException(
                                "Unexpected end of input inside string escape at position " + pos,
                                pos, "unterminated string escape");
                    }
                    char escaped = input.charAt(pos);
                    sb.append(unescape(escaped, pos));
                } else {
                    sb.append(c);
                }
                pos++;
            }
            if (pos >= input.length()) {
                throw new PolicyParseException(
                        "Unterminated string starting at position " + startPos,
                        startPos, "unterminated string literal");
            }
            expectChar('"');
            return sb.toString();
        }

        private char unescape(char escaped, int escapePos) throws PolicyParseException {
            return switch (escaped) {
                case '"'  -> '"';
                case '\\' -> '\\';
                case '/'  -> '/';
                case 'n'  -> '\n';
                case 'r'  -> '\r';
                case 't'  -> '\t';
                case 'b'  -> '\b';
                case 'f'  -> '\f';
                default   -> throw new PolicyParseException(
                        String.format("Unknown escape sequence '\\%c' at position %d", escaped, escapePos),
                        escapePos, "unknown escape sequence");
            };
        }

        private void parseNull() throws PolicyParseException {
            expectLiteral("null");
        }

        private void expectLiteral(String literal) throws PolicyParseException {
            int startPos = pos;
            if (pos + literal.length() > input.length()
                    || !input.startsWith(literal, pos)) {
                throw new PolicyParseException(
                        String.format("Expected \"%s\" at position %d", literal, startPos),
                        startPos,
                        "expected literal \"" + literal + "\"");
            }
            pos += literal.length();
        }

        private void skipValue() throws PolicyParseException {
            skipWhitespace();
            char c = peek();
            if (c == '"') {
                parseString();
            } else if (c == '{') {
                skipObject();
            } else if (c == '[') {
                skipArray();
            } else if (c == 'n') {
                parseNull();
            } else if (c == 't') {
                expectLiteral("true");
            } else if (c == 'f') {
                expectLiteral("false");
            } else {
                skipNumber();
            }
        }

        private void skipObject() throws PolicyParseException {
            expectChar('{');
            skipWhitespace();
            while (peek() != '}') {
                parseString();
                skipWhitespace();
                expectChar(':');
                skipWhitespace();
                skipValue();
                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar('}');
        }

        private void skipArray() throws PolicyParseException {
            expectChar('[');
            skipWhitespace();
            while (peek() != ']') {
                skipValue();
                skipWhitespace();
                if (peek() == ',') {
                    advance();
                    skipWhitespace();
                }
            }
            expectChar(']');
        }

        private void skipNumber() throws PolicyParseException {
            int startPos = pos;
            if (pos < input.length() && input.charAt(pos) == '-') pos++;
            while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
            if (pos < input.length() && input.charAt(pos) == '.') {
                pos++;
                while (pos < input.length() && Character.isDigit(input.charAt(pos))) pos++;
            }
            if (pos == startPos) {
                throw new PolicyParseException(
                        "Unexpected character '" + peek() + "' at position " + pos,
                        pos, "unexpected character");
            }
        }

        private void skipWhitespace() {
            while (pos < input.length() && Character.isWhitespace(input.charAt(pos))) {
                pos++;
            }
        }

        private char peek() throws PolicyParseException {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new PolicyParseException(
                        "Unexpected end of input at position " + pos,
                        pos, "unexpected end of input");
            }
            return input.charAt(pos);
        }

        private void advance() {
            pos++;
        }

        private void expectChar(char expected) throws PolicyParseException {
            skipWhitespace();
            if (pos >= input.length()) {
                throw new PolicyParseException(
                        String.format("Expected '%c' but reached end of input at position %d",
                                expected, pos),
                        pos,
                        "expected '" + expected + "' but reached end of input");
            }
            char actual = input.charAt(pos);
            if (actual != expected) {
                throw new PolicyParseException(
                        String.format("Expected '%c' but found '%c' at position %d",
                                expected, actual, pos),
                        pos,
                        "expected '" + expected + "' but found '" + actual + "'");
            }
            pos++;
        }

        private <T> void requireField(T value, String fieldName) throws PolicyParseException {
            if (value == null) {
                throw new PolicyParseException(
                        "Missing required field \"" + fieldName + "\"",
                        pos,
                        "missing required field \"" + fieldName + "\"");
            }
        }

    }
}
