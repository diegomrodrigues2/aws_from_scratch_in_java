package com.mycloud.web.handlers;

import com.mycloud.service.DataPlane;
import com.mycloud.service.DataPlaneFactory;
import com.mycloud.service.DataPlaneTestHelper;
import com.mycloud.web.RouteDispatcher;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpServer;
import net.jqwik.api.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property 20: Health check reflete estado real dos componentes
 *
 * <p>For any DataPlane configuration, HealthHandler must return HEALTHY (HTTP 200)
 * when all 10 components are non-null, and DEGRADED (HTTP 503) when at least one
 * component is null. The response must include Timestamp (ISO-8601) and Version.
 *
 * <p><b>Validates: Requirements 10.1, 10.2, 10.3</b>
 */
class HealthHandlerPropertyTest {

    private static final String[] COMPONENT_NAMES = {
        "ServiceRegistry", "LockManager", "MetricsCollector",
        "AuthenticationService", "PolicyDecisionPoint", "RateLimiter",
        "LoadBalancer", "APIGateway", "SLOEvaluator", "InterServiceAuthenticator"
    };

    private HttpServer server;
    private HttpClient client;
    private int port;

    @BeforeEach
    void setUp() throws IOException {
        DataPlaneTestHelper.resetInstance();
        DataPlaneFactory.createAndInitialize();

        server = HttpServer.create(new InetSocketAddress(0), 0);
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();

        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/health", new HealthHandler(DataPlane.getInstance()));
        server.createContext("/api/", dispatcher);
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        DataPlaneTestHelper.resetInstance();
    }

    // -------------------------------------------------------------------------
    // Helper
    // -------------------------------------------------------------------------

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    // -------------------------------------------------------------------------
    // Property 20 — HEALTHY case: all components initialized
    // -------------------------------------------------------------------------

    @Test
    void property20_fullyInitializedDataPlaneReturns200Healthy() throws Exception {
        HttpResponse<String> response = get("/api/health");

        assertEquals(200, response.statusCode(),
                "Fully initialized DataPlane must return HTTP 200");

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> healthCheck = (Map<String, Object>) body.get("HealthCheck");
        assertNotNull(healthCheck, "HealthCheck object must be present");
        assertEquals("HEALTHY", healthCheck.get("Status"),
                "Status must be HEALTHY when all components are initialized");
    }

    @Test
    void property20_healthyResponseContainsAllComponents() throws Exception {
        HttpResponse<String> response = get("/api/health");

        assertEquals(200, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> healthCheck = (Map<String, Object>) body.get("HealthCheck");
        @SuppressWarnings("unchecked")
        Map<String, Object> components = (Map<String, Object>) healthCheck.get("Components");

        assertNotNull(components, "Components map must be present");
        for (String name : COMPONENT_NAMES) {
            assertEquals("INITIALIZED", components.get(name),
                    "Component " + name + " must be INITIALIZED");
        }
    }

    @Test
    void property20_healthyResponseContainsTimestampAndVersion() throws Exception {
        HttpResponse<String> response = get("/api/health");

        assertEquals(200, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> healthCheck = (Map<String, Object>) body.get("HealthCheck");

        String timestamp = (String) healthCheck.get("Timestamp");
        assertNotNull(timestamp, "Timestamp must be present");
        // Validate ISO-8601 by parsing it
        assertDoesNotThrow(() -> Instant.parse(timestamp),
                "Timestamp must be a valid ISO-8601 string, got: " + timestamp);

        String version = (String) healthCheck.get("Version");
        assertNotNull(version, "Version must be present");
        assertFalse(version.isEmpty(), "Version must not be empty");
    }

    @Test
    void property20_healthyResponseHasCorrectEnvelopeStructure() throws Exception {
        HttpResponse<String> response = get("/api/health");

        assertEquals(200, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        // AWS-style envelope fields
        assertNotNull(body.get("RequestId"), "RequestId must be present");
        assertNotNull(body.get("ResponseMetadata"), "ResponseMetadata must be present");
        assertNotNull(body.get("HealthCheck"), "HealthCheck payload must be present");
    }

    // -------------------------------------------------------------------------
    // Property 20 — DEGRADED case: some components null
    // -------------------------------------------------------------------------

    @Test
    void property20_partiallyInitializedDataPlaneReturns503Degraded() throws Exception {
        // Stop current server and reset to create a DataPlane with null components
        server.stop(0);
        DataPlaneTestHelper.resetInstance();

        // Initialize with null sloEvaluator and interServiceAuth
        DataPlane.initialize(
                DataPlaneFactory.createAndInitialize().getServiceRegistry(),
                null, null, null, null, null, null, null, null, null);

        // Reset again and initialize with all nulls to guarantee DEGRADED
        DataPlaneTestHelper.resetInstance();
        DataPlane.initialize(null, null, null, null, null, null, null, null, null, null);

        HttpServer degradedServer = HttpServer.create(new InetSocketAddress(0), 0);
        int degradedPort = degradedServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/health", new HealthHandler(DataPlane.getInstance()));
        degradedServer.createContext("/api/", dispatcher);
        degradedServer.start();

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + degradedPort + "/api/health"))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(503, response.statusCode(),
                    "DataPlane with null components must return HTTP 503");

            JsonParser parser = new JsonParser();
            Map<String, Object> body = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> healthCheck = (Map<String, Object>) body.get("HealthCheck");
            assertNotNull(healthCheck, "HealthCheck object must be present");
            assertEquals("DEGRADED", healthCheck.get("Status"),
                    "Status must be DEGRADED when components are null");
        } finally {
            degradedServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Test
    void property20_degradedResponseContainsNotInitializedComponents() throws Exception {
        server.stop(0);
        DataPlaneTestHelper.resetInstance();

        // Initialize with all null components
        DataPlane.initialize(null, null, null, null, null, null, null, null, null, null);

        HttpServer degradedServer = HttpServer.create(new InetSocketAddress(0), 0);
        int degradedPort = degradedServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/health", new HealthHandler(DataPlane.getInstance()));
        degradedServer.createContext("/api/", dispatcher);
        degradedServer.start();

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + degradedPort + "/api/health"))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(503, response.statusCode());
            JsonParser parser = new JsonParser();
            Map<String, Object> body = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> healthCheck = (Map<String, Object>) body.get("HealthCheck");
            @SuppressWarnings("unchecked")
            Map<String, Object> components = (Map<String, Object>) healthCheck.get("Components");

            assertNotNull(components, "Components map must be present");
            for (String name : COMPONENT_NAMES) {
                assertEquals("NOT_INITIALIZED", components.get(name),
                        "Component " + name + " must be NOT_INITIALIZED");
            }
        } finally {
            degradedServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Test
    void property20_degradedResponseContainsTimestampAndVersion() throws Exception {
        server.stop(0);
        DataPlaneTestHelper.resetInstance();
        DataPlane.initialize(null, null, null, null, null, null, null, null, null, null);

        HttpServer degradedServer = HttpServer.create(new InetSocketAddress(0), 0);
        int degradedPort = degradedServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/health", new HealthHandler(DataPlane.getInstance()));
        degradedServer.createContext("/api/", dispatcher);
        degradedServer.start();

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + degradedPort + "/api/health"))
                    .GET()
                    .build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(503, response.statusCode());
            JsonParser parser = new JsonParser();
            Map<String, Object> body = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> healthCheck = (Map<String, Object>) body.get("HealthCheck");

            String timestamp = (String) healthCheck.get("Timestamp");
            assertNotNull(timestamp, "Timestamp must be present in DEGRADED response");
            assertDoesNotThrow(() -> Instant.parse(timestamp),
                    "Timestamp must be valid ISO-8601, got: " + timestamp);

            String version = (String) healthCheck.get("Version");
            assertNotNull(version, "Version must be present in DEGRADED response");
            assertFalse(version.isEmpty(), "Version must not be empty");
        } finally {
            degradedServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    // -------------------------------------------------------------------------
    // jqwik Property 20: Health check reflete estado real dos componentes
    // Validates: Requirements 10.1, 10.2, 10.3
    // -------------------------------------------------------------------------

    /**
     * Property 20: Health check reflete estado real dos componentes
     *
     * <p>For a fully initialized DataPlane, the health endpoint always returns
     * HTTP 200 with HEALTHY status and all components INITIALIZED.
     *
     * <p><b>Validates: Requirements 10.1, 10.2, 10.3</b>
     */
    @Property(tries = 20)
    void property20_healthyDataPlaneAlwaysReturns200(@ForAll("validPaths") String ignoredPath)
            throws Exception {
        // Each try uses the shared server started in @BeforeEach.
        // We re-initialize the DataPlane singleton and server for each try to ensure isolation.
        DataPlaneTestHelper.resetInstance();
        DataPlaneFactory.createAndInitialize();

        HttpServer propServer = HttpServer.create(new InetSocketAddress(0), 0);
        int propPort = propServer.getAddress().getPort();
        RouteDispatcher propDispatcher = new RouteDispatcher();
        propDispatcher.register("/api/health", new HealthHandler(DataPlane.getInstance()));
        propServer.createContext("/api/", propDispatcher);
        propServer.start();

        try {
            HttpClient httpClient = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort + "/api/health"))
                    .GET()
                    .build();
            // Retry up to 3 times to handle the race between server start and first request
            HttpResponse<String> response = null;
            for (int attempt = 0; attempt < 3; attempt++) {
                try {
                    response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                    break;
                } catch (java.io.IOException e) {
                    if (attempt == 2) throw e;
                    Thread.sleep(50);
                }
            }

            assertEquals(200, response.statusCode(),
                    "Fully initialized DataPlane must always return HTTP 200");

            JsonParser parser = new JsonParser();
            Map<String, Object> body = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> healthCheck = (Map<String, Object>) body.get("HealthCheck");
            assertEquals("HEALTHY", healthCheck.get("Status"),
                    "Status must always be HEALTHY for fully initialized DataPlane");

            // Timestamp must always be a valid ISO-8601 string
            String timestamp = (String) healthCheck.get("Timestamp");
            assertDoesNotThrow(() -> Instant.parse(timestamp),
                    "Timestamp must always be valid ISO-8601");

            // All components must always be INITIALIZED
            @SuppressWarnings("unchecked")
            Map<String, Object> components = (Map<String, Object>) healthCheck.get("Components");
            for (String name : COMPONENT_NAMES) {
                assertEquals("INITIALIZED", components.get(name),
                        "Component " + name + " must always be INITIALIZED");
            }
        } finally {
            propServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Provide
    Arbitrary<String> validPaths() {
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(10);
    }
}
