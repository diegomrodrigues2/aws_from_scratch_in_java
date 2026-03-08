package com.mycloud.storage.serialization;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class JsonUtilTest {

    @Test
    void parseObjectPreservesLargeIntegralValues() {
        Map<String, Object> parsed = JsonUtil.parseObject("{\"value\":9007199254740993}");

        Object value = parsed.get("value");
        assertInstanceOf(Long.class, value);
        assertEquals(9_007_199_254_740_993L, value);
    }
}
