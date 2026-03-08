package com.mycloud.web;

import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for RouteDispatcher routing and CORS properties.
 *
 * <p>Uses a real HttpServer on a random port (0) and java.net.http.HttpClient
 * to make actual HTTP calls.
 *
 * <p><b>Property 10: Roteamento correto de requisições</b><br>
 * Validates: Requirements 1.3
 *
 * <p><b>Property 11: Path não registrado retorna 404, método não suportado retorna 405</b><br>
 * Validates: Requirements 1.4, 1.5
 *
 * <p><b>Property 12: CORS headers presentes em todas as respostas</b><br>
 * Validates: Requirements 1.6
 */
class RouteDispatcherPropertyTest {

    private HttpServer server;
    private HttpClient client;
    private int port;
    private RouteDispatcher dispatcher;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();
        dispatcher = new RouteDispatcher();
        server.createContext("/", dispatcher);
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    // -------------------------------------------------------------------------
    // Simple handler that returns a fixed JSON payload
    // -------------------------------------------------------------------------

    static class FixedResponseHandler extends HandlerTemplate {
        private final String responseKey;
        private final String responseValue;
        private final Set<String> methods;

        FixedResponseHandler(String responseKey, String responseValue, String... methods) {
            this.responseKey = responseKey;
            this.responseValue = responseValue;
            this.methods = Set.of(methods);
        }

        @Override
        protected Set<String> supportedMethods() {
            return methods;
        }

        @Override
        protected void validate(Map<String, String> params) throws ValidationException {
            // no-op
        }

        @Override
        protected Object execute(Map<String, String> params, HttpExchange exchange) {
            return Map.of(responseKey, responseValue);
        }
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> options(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private void assertCorsHeaders(HttpResponse<String> response) {
        assertNotNull(response.headers().firstValue("Access-Control-Allow-Origin").orElse(null),
                "Access-Control-Allow-Origin must be present");
        assertNotNull(response.headers().firstValue("Access-Control-Allow-Methods").orElse(null),
                "Access-Control-Allow-Methods must be present");
        assertNotNull(response.headers().firstValue("Access-Control-Allow-Headers").orElse(null),
                "Access-Control-Allow-Headers must be present");
    }

    // -------------------------------------------------------------------------
    // Property 10: Roteamento correto de requisições
    // Validates: Requirements 1.3
    // -------------------------------------------------------------------------

    @Test
    void property10_registeredPathAndMethodDelegatesToCorrectHandler() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "services", "GET"));
        server.start();

        HttpResponse<String> response = get("/api/services");

        assertEquals(200, response.statusCode(),
                "Registered path with supported method must return 200");
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        assertEquals("services", body.get("Handler"),
                "Response must come from the registered handler");
    }

    @Test
    void property10_longestPrefixMatchWins() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "base", "GET"));
        dispatcher.register("/api/services/health", new FixedResponseHandler("Handler", "health", "GET"));
        server.start();

        HttpResponse<String> response = get("/api/services/health");

        assertEquals(200, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        assertEquals("health", body.get("Handler"),
                "Longest prefix must win when multiple handlers match");
    }

    @Test
    void property10_basePathStillRoutesCorrectly() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "base", "GET"));
        dispatcher.register("/api/services/health", new FixedResponseHandler("Handler", "health", "GET"));
        server.start();

        HttpResponse<String> response = get("/api/services");

        assertEquals(200, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        assertEquals("base", body.get("Handler"),
                "Base path must still route to its own handler");
    }

    @Test
    void property10_multipleHandlersEachRouteCorrectly() throws Exception {
        dispatcher.register("/api/health", new FixedResponseHandler("Handler", "health", "GET"));
        dispatcher.register("/api/metrics", new FixedResponseHandler("Handler", "metrics", "GET"));
        server.start();

        JsonParser parser = new JsonParser();

        HttpResponse<String> healthResponse = get("/api/health");
        assertEquals(200, healthResponse.statusCode());
        assertEquals("health", parser.parseObject(healthResponse.body()).get("Handler"));

        HttpResponse<String> metricsResponse = get("/api/metrics");
        assertEquals(200, metricsResponse.statusCode());
        assertEquals("metrics", parser.parseObject(metricsResponse.body()).get("Handler"));
    }

    // -------------------------------------------------------------------------
    // Property 11: Path não registrado retorna 404, método não suportado retorna 405
    // Validates: Requirements 1.4, 1.5
    // -------------------------------------------------------------------------

    @Test
    void property11_unregisteredPathReturns404() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "services", "GET"));
        server.start();

        HttpResponse<String> response = get("/api/unknown");

        assertEquals(404, response.statusCode(),
                "Unregistered path must return HTTP 404");
    }

    @Test
    void property11_unregisteredPathErrorCodeIsResourceNotFoundException() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "services", "GET"));
        server.start();

        HttpResponse<String> response = get("/api/unknown");

        assertEquals(404, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error object must be present in 404 response");
        assertEquals("ResourceNotFoundException", error.get("Code"),
                "Error.Code must be 'ResourceNotFoundException' for unregistered paths");
    }

    @Test
    void property11_unsupportedMethodReturns405() throws Exception {
        // Handler only supports GET
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "services", "GET"));
        server.start();

        HttpResponse<String> response = post("/api/services");

        assertEquals(405, response.statusCode(),
                "Unsupported method on registered path must return HTTP 405");
    }

    @Test
    void property11_unsupportedMethodErrorCodeIsMethodNotAllowedException() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "services", "GET"));
        server.start();

        HttpResponse<String> response = post("/api/services");

        assertEquals(405, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error object must be present in 405 response");
        assertEquals("MethodNotAllowedException", error.get("Code"),
                "Error.Code must be 'MethodNotAllowedException' for unsupported methods");
    }

    @Test
    void property11_emptyPathReturns404WhenNoHandlerRegistered() throws Exception {
        server.start();

        HttpResponse<String> response = get("/api/nonexistent");

        assertEquals(404, response.statusCode());
    }

    // -------------------------------------------------------------------------
    // Property 12: CORS headers presentes em todas as respostas
    // Validates: Requirements 1.6
    // -------------------------------------------------------------------------

    @Test
    void property12_corsHeadersPresentOnSuccessResponse() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "ok", "GET"));
        server.start();

        HttpResponse<String> response = get("/api/services");

        assertEquals(200, response.statusCode());
        assertCorsHeaders(response);
    }

    @Test
    void property12_corsHeadersPresentOn404Response() throws Exception {
        server.start();

        HttpResponse<String> response = get("/api/unknown");

        assertEquals(404, response.statusCode());
        assertCorsHeaders(response);
    }

    @Test
    void property12_corsHeadersPresentOn405Response() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "ok", "GET"));
        server.start();

        HttpResponse<String> response = post("/api/services");

        assertEquals(405, response.statusCode());
        assertCorsHeaders(response);
    }

    @Test
    void property12_corsHeadersPresentOnOptionsResponse() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "ok", "GET"));
        server.start();

        HttpResponse<String> response = options("/api/services");

        assertEquals(200, response.statusCode(),
                "OPTIONS preflight must return HTTP 200");
        assertCorsHeaders(response);
    }

    @Test
    void property12_corsAllowOriginIsWildcard() throws Exception {
        dispatcher.register("/api/services", new FixedResponseHandler("Handler", "ok", "GET"));
        server.start();

        HttpResponse<String> response = get("/api/services");

        String origin = response.headers().firstValue("Access-Control-Allow-Origin").orElse(null);
        assertEquals("*", origin,
                "Access-Control-Allow-Origin must be '*'");
    }

    @Test
    void property12_corsHeadersPresentOn500Response() throws Exception {
        dispatcher.register("/api/crash", new HandlerTemplate() {
            @Override
            protected Set<String> supportedMethods() { return Set.of("GET"); }

            @Override
            protected void validate(Map<String, String> params) throws ValidationException {}

            @Override
            protected Object execute(Map<String, String> params, HttpExchange exchange) {
                throw new RuntimeException("crash");
            }
        });
        server.start();

        HttpResponse<String> response = get("/api/crash");

        assertEquals(500, response.statusCode());
        assertCorsHeaders(response);
    }
}
