package com.mycloud.compute.serialization;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Package-private helpers for extracting typed values from a parsed JSON map.
 */
final class JsonUtil {

    private JsonUtil() {}

    static String str(Map<String, Object> m, String key) {
        return (String) m.get(key);
    }

    static long lng(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).longValue();
    }

    static int intVal(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).intValue();
    }

    static boolean bool(Map<String, Object> m, String key) {
        return (Boolean) m.get(key);
    }

    @SuppressWarnings("unchecked")
    static List<String> strList(Map<String, Object> m, String key) {
        List<Object> raw = (List<Object>) m.get(key);
        if (raw == null) return null;
        List<String> result = new ArrayList<>(raw.size());
        for (Object item : raw) {
            result.add((String) item);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    static Map<String, String> strMap(Map<String, Object> m, String key) {
        Map<String, Object> raw = (Map<String, Object>) m.get(key);
        if (raw == null) return null;
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            result.put(entry.getKey(), (String) entry.getValue());
        }
        return result;
    }

    static <T extends Enum<T>> T enumVal(Map<String, Object> m, String key, Class<T> type) {
        String value = str(m, key);
        if (value == null) return null;
        return Enum.valueOf(type, value);
    }
}
