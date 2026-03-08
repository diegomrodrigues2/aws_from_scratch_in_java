package com.mycloud.web.json;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;

/**
 * Serializes Java objects to JSON strings without external dependencies.
 * Supports compact (default) and pretty-print modes.
 * Field names for POJOs/records are converted to PascalCase (AWS-style).
 */
public final class JsonSerializer {

    private static final String INDENT = "  ";

    /** Serializes the given object to a compact JSON string. */
    public String serialize(Object obj) {
        StringBuilder sb = new StringBuilder();
        writeValue(obj, sb, false, 0);
        return sb.toString();
    }

    /** Serializes the given object to a pretty-printed JSON string (2-space indentation). */
    public String serializePretty(Object obj) {
        StringBuilder sb = new StringBuilder();
        writeValue(obj, sb, true, 0);
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Core dispatch
    // -------------------------------------------------------------------------

    private void writeValue(Object obj, StringBuilder sb, boolean pretty, int depth) {
        if (obj == null) {
            sb.append("null");
        } else if (obj instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (obj instanceof Number n) {
            sb.append(serializeNumber(n));
        } else if (obj instanceof String s) {
            sb.append(serializeString(s));
        } else if (obj instanceof Instant instant) {
            sb.append(serializeString(instant.toString()));
        } else if (obj instanceof Enum<?> e) {
            sb.append(serializeString(e.name()));
        } else if (obj instanceof Map<?, ?> map) {
            writeMap(map, sb, pretty, depth);
        } else if (obj instanceof Collection<?> col) {
            writeCollection(col, sb, pretty, depth);
        } else if (obj.getClass().isArray()) {
            writeArray(obj, sb, pretty, depth);
        } else {
            writeObject(obj, sb, pretty, depth);
        }
    }

    // -------------------------------------------------------------------------
    // Primitives
    // -------------------------------------------------------------------------

    private String serializeString(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"'  -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '/'  -> sb.append("\\/");
                case '\n' -> sb.append("\\n");
                case '\t' -> sb.append("\\t");
                case '\r' -> sb.append("\\r");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    private String serializeNumber(Number n) {
        if (n instanceof Double d) {
            if (d.isInfinite() || d.isNaN()) {
                throw new IllegalArgumentException("Cannot serialize non-finite double: " + d);
            }
            // Avoid scientific notation for whole doubles when possible
            if (d == Math.floor(d) && !Double.isInfinite(d) && Math.abs(d) < 1e15) {
                long lv = d.longValue();
                return Long.toString(lv) + ".0";
            }
            return Double.toString(d);
        }
        if (n instanceof Float f) {
            if (f.isInfinite() || f.isNaN()) {
                throw new IllegalArgumentException("Cannot serialize non-finite float: " + f);
            }
            return Float.toString(f);
        }
        return n.toString();
    }

    // -------------------------------------------------------------------------
    // Map → JSON object
    // -------------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private void writeMap(Map<?, ?> rawMap, StringBuilder sb, boolean pretty, int depth) {
        Map<String, ?> map = (Map<String, ?>) rawMap;
        sb.append('{');
        boolean first = true;
        for (Map.Entry<String, ?> entry : map.entrySet()) {
            if (!first) sb.append(',');
            if (pretty) {
                sb.append('\n');
                appendIndent(sb, depth + 1);
            }
            sb.append(serializeString(entry.getKey()));
            sb.append(':');
            if (pretty) sb.append(' ');
            writeValue(entry.getValue(), sb, pretty, depth + 1);
            first = false;
        }
        if (pretty && !map.isEmpty()) {
            sb.append('\n');
            appendIndent(sb, depth);
        }
        sb.append('}');
    }

    // -------------------------------------------------------------------------
    // Collection → JSON array
    // -------------------------------------------------------------------------

    private void writeCollection(Collection<?> col, StringBuilder sb, boolean pretty, int depth) {
        sb.append('[');
        boolean first = true;
        for (Object item : col) {
            if (!first) sb.append(',');
            if (pretty) {
                sb.append('\n');
                appendIndent(sb, depth + 1);
            }
            writeValue(item, sb, pretty, depth + 1);
            first = false;
        }
        if (pretty && !col.isEmpty()) {
            sb.append('\n');
            appendIndent(sb, depth);
        }
        sb.append(']');
    }

    // -------------------------------------------------------------------------
    // Primitive array → JSON array
    // -------------------------------------------------------------------------

    private void writeArray(Object arr, StringBuilder sb, boolean pretty, int depth) {
        // Convert to Object[] via reflection-free approach using instanceof patterns
        sb.append('[');
        int length = java.lang.reflect.Array.getLength(arr);
        for (int i = 0; i < length; i++) {
            if (i > 0) sb.append(',');
            if (pretty) {
                sb.append('\n');
                appendIndent(sb, depth + 1);
            }
            writeValue(java.lang.reflect.Array.get(arr, i), sb, pretty, depth + 1);
        }
        if (pretty && length > 0) {
            sb.append('\n');
            appendIndent(sb, depth);
        }
        sb.append(']');
    }

    // -------------------------------------------------------------------------
    // POJO / Record → JSON object via getter reflection (PascalCase AWS-style)
    // -------------------------------------------------------------------------

    private void writeObject(Object obj, StringBuilder sb, boolean pretty, int depth) {
        Class<?> clazz = obj.getClass();
        Method[] methods = clazz.getDeclaredMethods();

        sb.append('{');
        boolean first = true;
        for (Method method : methods) {
            if (!isGetter(method)) continue;

            String fieldName = getterToPascalCase(method.getName());
            Object value;
            try {
                method.setAccessible(true);
                value = method.invoke(obj);
            } catch (Exception e) {
                throw new IllegalArgumentException(
                        "Failed to invoke getter " + method.getName() + " on " + clazz.getName(), e);
            }

            if (!first) sb.append(',');
            if (pretty) {
                sb.append('\n');
                appendIndent(sb, depth + 1);
            }
            sb.append(serializeString(fieldName));
            sb.append(':');
            if (pretty) sb.append(' ');
            writeValue(value, sb, pretty, depth + 1);
            first = false;
        }
        if (pretty && !first) {
            sb.append('\n');
            appendIndent(sb, depth);
        }
        sb.append('}');
    }

    // -------------------------------------------------------------------------
    // Getter detection and PascalCase conversion
    // -------------------------------------------------------------------------

    /**
     * Returns true if the method is a getter:
     * - starts with "get" (and has more chars after) or "is"
     * - takes no parameters
     * - returns a non-void type
     * - is not from Object (getClass, etc.)
     */
    private boolean isGetter(Method method) {
        String name = method.getName();
        if (method.getParameterCount() != 0) return false;
        if (method.getReturnType() == void.class) return false;
        if (method.getDeclaringClass() == Object.class) return false;

        boolean isGetPrefix = name.startsWith("get") && name.length() > 3;
        boolean isIsPrefix  = name.startsWith("is")  && name.length() > 2
                              && (method.getReturnType() == boolean.class
                                  || method.getReturnType() == Boolean.class);
        return isGetPrefix || isIsPrefix;
    }

    /**
     * Converts a getter name to a PascalCase JSON field name.
     * getServiceId()  → "ServiceId"
     * isExpired()     → "Expired"
     */
    private String getterToPascalCase(String methodName) {
        String stripped;
        if (methodName.startsWith("get")) {
            stripped = methodName.substring(3);
        } else { // "is"
            stripped = methodName.substring(2);
        }
        if (stripped.isEmpty()) return stripped;
        // Already PascalCase after stripping prefix — just ensure first char is upper
        return Character.toUpperCase(stripped.charAt(0)) + stripped.substring(1);
    }

    // -------------------------------------------------------------------------
    // Indentation helper
    // -------------------------------------------------------------------------

    private void appendIndent(StringBuilder sb, int depth) {
        for (int i = 0; i < depth; i++) {
            sb.append(INDENT);
        }
    }
}
