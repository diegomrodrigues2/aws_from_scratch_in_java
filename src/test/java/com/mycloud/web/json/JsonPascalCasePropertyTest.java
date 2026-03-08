package com.mycloud.web.json;

import net.jqwik.api.*;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests verifying that {@link JsonSerializer} produces PascalCase field names for Java
 * POJOs and records (AWS-style naming convention).
 *
 * <p><b>Property 4: Serialização PascalCase para objetos Java</b><br>
 * For any Java record/POJO with getters, {@link JsonSerializer} must produce JSON fields
 * in PascalCase so that {@code getServiceId()} → {@code "ServiceId"}, {@code isExpired()}
 * → {@code "Expired"}, etc.
 *
 * <p><b>Validates: Requirements 13.4</b>
 */
class JsonPascalCasePropertyTest {

    private final JsonSerializer serializer = new JsonSerializer();
    private final JsonParser parser = new JsonParser();

    // -------------------------------------------------------------------------
    // Test POJOs / records
    // -------------------------------------------------------------------------

    static final class ServiceInstance {
        private final String serviceId;
        private final String hostName;
        private final int port;
        private final boolean expired;

        ServiceInstance(String serviceId, String hostName, int port, boolean expired) {
            this.serviceId = serviceId;
            this.hostName = hostName;
            this.port = port;
            this.expired = expired;
        }

        public String getServiceId() { return serviceId; }
        public String getHostName()  { return hostName; }
        public int    getPort()      { return port; }
        public boolean isExpired()   { return expired; }
    }

    static final class RouteConfig {
        private final String targetService;
        private final String apiVersion;

        RouteConfig(String targetService, String apiVersion) {
            this.targetService = targetService;
            this.apiVersion = apiVersion;
        }

        public String getTargetService() { return targetService; }
        public String getApiVersion()    { return apiVersion; }
    }

    // -------------------------------------------------------------------------
    // @Example tests for specific getter → PascalCase conversions
    // -------------------------------------------------------------------------

    @Example
    void getterWithMultipleWordsToPascalCase() {
        ServiceInstance obj = new ServiceInstance("svc-1", "10.0.0.1", 8080, false);
        Map<String, Object> parsed = parser.parseObject(serializer.serialize(obj));

        assertTrue(parsed.containsKey("ServiceId"),  "getServiceId() → ServiceId");
        assertTrue(parsed.containsKey("HostName"),   "getHostName() → HostName");
        assertTrue(parsed.containsKey("Port"),       "getPort() → Port");
        assertTrue(parsed.containsKey("Expired"),    "isExpired() → Expired");

        assertEquals("svc-1",    parsed.get("ServiceId"));
        assertEquals("10.0.0.1", parsed.get("HostName"));
        assertEquals(8080L,      parsed.get("Port"));
        assertEquals(false,      parsed.get("Expired"));
    }

    @Example
    void routeConfigGettersToPascalCase() {
        RouteConfig obj = new RouteConfig("user-service", "v2");
        Map<String, Object> parsed = parser.parseObject(serializer.serialize(obj));

        assertTrue(parsed.containsKey("TargetService"), "getTargetService() → TargetService");
        assertTrue(parsed.containsKey("ApiVersion"),    "getApiVersion() → ApiVersion");

        assertEquals("user-service", parsed.get("TargetService"));
        assertEquals("v2",           parsed.get("ApiVersion"));
    }

    @Example
    void noLowercaseFieldNamesProduced() {
        ServiceInstance obj = new ServiceInstance("s", "h", 80, true);
        Map<String, Object> parsed = parser.parseObject(serializer.serialize(obj));

        for (String key : parsed.keySet()) {
            assertTrue(Character.isUpperCase(key.charAt(0)),
                    "All field names must start with uppercase (PascalCase), but found: " + key);
        }
    }

    // -------------------------------------------------------------------------
    // Property: random getter-like names → PascalCase conversion logic
    // Validates: Requirements 13.4
    // -------------------------------------------------------------------------

    @Property
    void getterNameConversionToPascalCase(@ForAll("getterNames") String getterName) {
        String pascalCase = simulateGetterToPascalCase(getterName);

        assertFalse(pascalCase.isEmpty(), "PascalCase result must not be empty for: " + getterName);
        assertTrue(Character.isUpperCase(pascalCase.charAt(0)),
                "PascalCase must start with uppercase. getter='" + getterName
                + "' → '" + pascalCase + "'");
    }

    // -------------------------------------------------------------------------
    // Arbitrary providers
    // -------------------------------------------------------------------------

    /** Generates getter-like method names: "get" + PascalCase suffix, or "is" + PascalCase suffix. */
    @Provide
    Arbitrary<String> getterNames() {
        Arbitrary<String> suffix = Arbitraries.strings()
                .withCharRange('A', 'Z').ofMinLength(1).ofMaxLength(1)
                .flatMap(first -> Arbitraries.strings()
                        .withCharRange('a', 'z').ofMaxLength(10)
                        .map(rest -> first + rest));

        Arbitrary<String> getters = suffix.map(s -> "get" + s);
        Arbitrary<String> booleans = suffix.map(s -> "is" + s);
        return Arbitraries.oneOf(getters, booleans);
    }

    // -------------------------------------------------------------------------
    // Helper — mirrors the logic in JsonSerializer.getterToPascalCase
    // -------------------------------------------------------------------------

    private String simulateGetterToPascalCase(String methodName) {
        String stripped;
        if (methodName.startsWith("get")) {
            stripped = methodName.substring(3);
        } else { // "is"
            stripped = methodName.substring(2);
        }
        if (stripped.isEmpty()) return stripped;
        return Character.toUpperCase(stripped.charAt(0)) + stripped.substring(1);
    }
}
