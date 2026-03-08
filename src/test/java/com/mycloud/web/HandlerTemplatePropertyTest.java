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
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for HandlerTemplate response envelope properties.
 *
 * <p>Uses a real HttpServer on a random port (0) and java.net.http.HttpClient
 * to make actual HTTP calls, since HttpExchange is an abstract JDK class.
 *
 * <p><b>Property 6: Envelope de resposta de sucesso contém campos obrigatórios</b><br>
 * Validates: Requirements 2.1, 3.5
 *
 * <p><b>Property 7: Envelope de erro contém campos obrigatórios</b><br>
 * Validates: Requirements 2.2
 *
 * <p><b>Property 8: Exceções não tratadas resultam em HTTP 500</b><br>
 * Validates: Requirements 3.3
 *
 * <p><b>Property 9: Falha de validação resulta em HTTP 400</b><br>
 * Validates: Requirements 3.4
 */
class HandlerTemplatePropertyTest {

    private static final Pattern UUID_PATTERN =
            Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");

    private HttpServer server;
    private HttpClient client;
    private int port;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    // -------------------------------------------------------------------------
    // Concrete test handler implementations
    // -------------------------------------------------------------------------

    /** Handler that always succeeds, returning a fixed payload. */
    static class SuccessHandler extends HandlerTemplate {
        private final Object payload;

        SuccessHandler(Object payload) {
            this.payload = payload;
        }

        @Override
        protected Set<String> supportedMethods() {
            return Set.of("GET");
        }

        @Override
        protected void validate(Map<String, String> params) throws ValidationException {
            // no-op — always valid
        }

        @Override
        protected Object execute(Map<String, String> params, HttpExchange exchange) {
            return payload;
        }
    }

    /** Handler whose validate() always throws ValidationException. */
    static class ValidationFailHandler extends HandlerTemplate {
        private final String errorMessage;

        ValidationFailHandler(String errorMessage) {
            this.errorMessage = errorMessage;
        }

        @Override
        protected Set<String> supportedMethods() {
            return Set.of("GET");
        }

        @Override
        protected void validate(Map<String, String> params) throws ValidationException {
            throw new ValidationException(errorMessage);
        }

        @Override
        protected Object execute(Map<String, String> params, HttpExchange exchange) {
            return null; // never reached
        }
    }

    /** Handler whose execute() always throws an unchecked RuntimeException. */
    static class RuntimeExceptionHandler extends HandlerTemplate {
        private final String errorMessage;

        RuntimeExceptionHandler(String errorMessage) {
            this.errorMessage = errorMessage;
        }

        @Override
        protected Set<String> supportedMethods() {
            return Set.of("GET");
        }

        @Override
        protected void validate(Map<String, String> params) throws ValidationException {
            // no-op
        }

        @Override
        protected Object execute(Map<String, String> params, HttpExchange exchange) {
            throw new RuntimeException(errorMessage);
        }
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

    private boolean isValidUuid(String value) {
        return value != null && UUID_PATTERN.matcher(value).matches();
    }

    // -------------------------------------------------------------------------
    // Property 6: Envelope de resposta de sucesso contém campos obrigatórios
    // Validates: Requirements 2.1, 3.5
    // -------------------------------------------------------------------------

    @Test
    void property6_successEnvelopeContainsRequestId() throws Exception {
        server.createContext("/test", new SuccessHandler(Map.of("Key", "Value")));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(200, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        String requestId = (String) body.get("RequestId");
        assertTrue(isValidUuid(requestId),
                "RequestId must be a valid UUID, got: " + requestId);
    }

    @Test
    void property6_successEnvelopeContainsResponseMetadata() throws Exception {
        server.createContext("/test", new SuccessHandler("hello"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(200, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) body.get("ResponseMetadata");
        assertNotNull(metadata, "ResponseMetadata must be present");

        String metaRequestId = (String) metadata.get("RequestId");
        assertTrue(isValidUuid(metaRequestId),
                "ResponseMetadata.RequestId must be a valid UUID, got: " + metaRequestId);

        assertEquals(body.get("RequestId"), metaRequestId,
                "ResponseMetadata.RequestId must equal top-level RequestId");
    }

    @Test
    void property6_successEnvelopeResponseMetadataContainsHttpStatusCode() throws Exception {
        server.createContext("/test", new SuccessHandler(null));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(200, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> metadata = (Map<String, Object>) body.get("ResponseMetadata");
        assertNotNull(metadata);

        Object statusCode = metadata.get("HTTPStatusCode");
        assertNotNull(statusCode, "ResponseMetadata.HTTPStatusCode must be present");
        assertEquals(200L, statusCode,
                "ResponseMetadata.HTTPStatusCode must be 200");
    }

    @Test
    void property6_successResponseHasContentTypeHeader() throws Exception {
        server.createContext("/test", new SuccessHandler(Map.of()));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(200, response.statusCode());
        String contentType = response.headers().firstValue("Content-Type").orElse(null);
        assertNotNull(contentType, "Content-Type header must be present");
        assertTrue(contentType.contains("application/json"),
                "Content-Type must be application/json, got: " + contentType);
    }

    @Test
    void property6_successResponseHasXAmznRequestIdHeader() throws Exception {
        server.createContext("/test", new SuccessHandler(Map.of()));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(200, response.statusCode());
        String xRequestId = response.headers().firstValue("X-Amzn-RequestId").orElse(null);
        assertNotNull(xRequestId, "X-Amzn-RequestId header must be present");
        assertTrue(isValidUuid(xRequestId),
                "X-Amzn-RequestId header must be a valid UUID, got: " + xRequestId);
    }

    @Test
    void property6_xAmznRequestIdHeaderMatchesBodyRequestId() throws Exception {
        server.createContext("/test", new SuccessHandler(Map.of()));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(200, response.statusCode());
        String headerRequestId = response.headers().firstValue("X-Amzn-RequestId").orElse(null);
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        String bodyRequestId = (String) body.get("RequestId");

        assertEquals(headerRequestId, bodyRequestId,
                "X-Amzn-RequestId header must match body RequestId");
    }

    // -------------------------------------------------------------------------
    // Property 7: Envelope de erro contém campos obrigatórios
    // Validates: Requirements 2.2
    // -------------------------------------------------------------------------

    @Test
    void property7_errorEnvelopeContainsErrorCode() throws Exception {
        server.createContext("/test", new ValidationFailHandler("bad input"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(400, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error object must be present");

        String code = (String) error.get("Code");
        assertNotNull(code, "Error.Code must be present");
        assertFalse(code.isEmpty(), "Error.Code must not be empty");
    }

    @Test
    void property7_errorEnvelopeContainsErrorMessage() throws Exception {
        server.createContext("/test", new ValidationFailHandler("bad input"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(400, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error object must be present");

        String message = (String) error.get("Message");
        assertNotNull(message, "Error.Message must be present");
        assertFalse(message.isEmpty(), "Error.Message must not be empty");
    }

    @Test
    void property7_errorEnvelopeContainsRequestId() throws Exception {
        server.createContext("/test", new ValidationFailHandler("bad input"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(400, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        String requestId = (String) body.get("RequestId");
        assertTrue(isValidUuid(requestId),
                "RequestId must be a valid UUID in error response, got: " + requestId);
    }

    @Test
    void property7_errorResponseHasContentTypeAndRequestIdHeaders() throws Exception {
        server.createContext("/test", new RuntimeExceptionHandler("boom"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(500, response.statusCode());
        String contentType = response.headers().firstValue("Content-Type").orElse(null);
        assertTrue(contentType != null && contentType.contains("application/json"),
                "Content-Type must be application/json on error responses");

        String xRequestId = response.headers().firstValue("X-Amzn-RequestId").orElse(null);
        assertTrue(isValidUuid(xRequestId),
                "X-Amzn-RequestId must be a valid UUID on error responses");
    }

    // -------------------------------------------------------------------------
    // Property 8: Exceções não tratadas resultam em HTTP 500
    // Validates: Requirements 3.3
    // -------------------------------------------------------------------------

    @Test
    void property8_uncaughtExceptionReturns500() throws Exception {
        server.createContext("/test", new RuntimeExceptionHandler("unexpected failure"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(500, response.statusCode(),
                "Uncaught exception must result in HTTP 500");
    }

    @Test
    void property8_uncaughtExceptionErrorCodeIsInternalServiceError() throws Exception {
        server.createContext("/test", new RuntimeExceptionHandler("something went wrong"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(500, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error object must be present in 500 response");
        assertEquals("InternalServiceError", error.get("Code"),
                "Error.Code must be 'InternalServiceError' for uncaught exceptions");
    }

    @Test
    void property8_uncaughtExceptionResponseIsValidErrorEnvelope() throws Exception {
        server.createContext("/test", new RuntimeExceptionHandler("crash"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(500, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        // Must have all required error envelope fields
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error);
        assertFalse(((String) error.get("Code")).isEmpty());
        assertFalse(((String) error.get("Message")).isEmpty());
        assertTrue(isValidUuid((String) body.get("RequestId")));
    }

    // -------------------------------------------------------------------------
    // Property 9: Falha de validação resulta em HTTP 400
    // Validates: Requirements 3.4
    // -------------------------------------------------------------------------

    @Test
    void property9_validationExceptionReturns400() throws Exception {
        server.createContext("/test", new ValidationFailHandler("invalid param"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(400, response.statusCode(),
                "ValidationException must result in HTTP 400");
    }

    @Test
    void property9_validationExceptionErrorCodeIsValidationException() throws Exception {
        server.createContext("/test", new ValidationFailHandler("param X is required"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(400, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error object must be present in 400 response");
        assertEquals("ValidationException", error.get("Code"),
                "Error.Code must be 'ValidationException' for validation failures");
    }

    @Test
    void property9_validationExceptionMessageIsPreserved() throws Exception {
        String expectedMessage = "param X is required";
        server.createContext("/test", new ValidationFailHandler(expectedMessage));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(400, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertEquals(expectedMessage, error.get("Message"),
                "Error.Message must contain the original validation error message");
    }

    @Test
    void property9_validationExceptionResponseIsValidErrorEnvelope() throws Exception {
        server.createContext("/test", new ValidationFailHandler("bad value"));
        server.start();

        HttpResponse<String> response = get("/test");

        assertEquals(400, response.statusCode());
        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error);
        assertFalse(((String) error.get("Code")).isEmpty());
        assertFalse(((String) error.get("Message")).isEmpty());
        assertTrue(isValidUuid((String) body.get("RequestId")));
    }
}
