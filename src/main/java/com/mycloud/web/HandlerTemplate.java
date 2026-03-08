package com.mycloud.web;

import com.mycloud.web.json.JsonSerializer;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * Template Method (GoF) — defines the fixed HTTP request processing lifecycle.
 *
 * <p>Lifecycle: extractParameters → validate → execute → serializeResponse → sendResponse
 *
 * <p>Concrete handlers implement only the business-logic hooks:
 * {@link #supportedMethods()}, {@link #validate(Map)}, and {@link #execute(Map, HttpExchange)}.
 */
public abstract class HandlerTemplate implements HttpHandler {

    private static final Logger LOGGER = Logger.getLogger(HandlerTemplate.class.getName());

    private final JsonSerializer serializer = new JsonSerializer();

    /**
     * Response status code to use for the current request.
     * Defaults to 200; concrete handlers may set this to a different value
     * (e.g. 503 for DEGRADED health) before returning from {@link #execute}.
     */
    protected int responseStatusCode = 200;

    // -------------------------------------------------------------------------
    // Template Method — fixed lifecycle (final: cannot be overridden)
    // -------------------------------------------------------------------------

    @Override
    public final void handle(HttpExchange exchange) throws IOException {
        responseStatusCode = 200;
        String requestId = UUID.randomUUID().toString();
        try {
            String method = exchange.getRequestMethod().toUpperCase();
            if (!supportedMethods().contains(method)) {
                throw new MethodNotAllowedException(method);
            }

            Map<String, String> params = extractParameters(exchange);
            validate(params);
            Object result = execute(params, exchange);

            Map<String, Object> responseMap = new ApiResponse(requestId, responseStatusCode, result).toMap();
            String json = serializer.serialize(responseMap);
            sendResponse(exchange, responseStatusCode, json, requestId);

        } catch (WebException e) {
            sendError(exchange, e.getStatusCode(), e.getCode(), e.getMessage(), requestId);
        } catch (Exception e) {
            LOGGER.severe("Unhandled exception [requestId=" + requestId + "]: " + e.getMessage());
            String message = e.getMessage() != null ? e.getMessage() : "Internal server error";
            sendError(exchange, 500, "InternalServiceError", message, requestId);
        }
    }

    // -------------------------------------------------------------------------
    // Abstract hooks — implemented by each concrete handler
    // -------------------------------------------------------------------------

    /** Returns the set of HTTP methods this handler supports (e.g. {@code Set.of("GET")}). */
    protected abstract Set<String> supportedMethods();

    /**
     * Validates the extracted parameters.
     *
     * @throws ValidationException if validation fails (results in HTTP 400)
     */
    protected abstract void validate(Map<String, String> params) throws ValidationException;

    /**
     * Executes the business logic and returns the payload to be serialized.
     *
     * @throws NotFoundException if a requested resource does not exist (results in HTTP 404)
     * @throws Exception         for any other unexpected error (results in HTTP 500)
     */
    protected abstract Object execute(Map<String, String> params, HttpExchange exchange) throws Exception;

    // -------------------------------------------------------------------------
    // Concrete helpers — available to all subclasses
    // -------------------------------------------------------------------------

    /**
     * Extracts path segments and query parameters from the request URI.
     *
     * <p>Path segments are stored as {@code "path[0]"}, {@code "path[1]"}, etc.
     * The full raw path is stored under the key {@code "path"}.
     * Query parameters are stored by their key names.
     *
     * <p>Example: {@code GET /api/services/my-svc?version=2}
     * produces: {@code {path="/api/services/my-svc", path[0]="api", path[1]="services", path[2]="my-svc", version="2"}}
     */
    protected Map<String, String> extractParameters(HttpExchange exchange) {
        Map<String, String> params = new LinkedHashMap<>();

        String rawPath = exchange.getRequestURI().getPath();
        params.put("path", rawPath);

        // Split path into indexed segments (skip empty parts from leading slash)
        String[] segments = rawPath.split("/");
        int index = 0;
        for (String segment : segments) {
            if (!segment.isEmpty()) {
                params.put("path[" + index + "]", segment);
                index++;
            }
        }

        // Parse query string: "key=value&key2=value2"
        String query = exchange.getRequestURI().getQuery();
        if (query != null && !query.isEmpty()) {
            for (String pair : query.split("&")) {
                int eq = pair.indexOf('=');
                if (eq > 0) {
                    String key = pair.substring(0, eq);
                    String value = pair.substring(eq + 1);
                    params.put(key, value);
                } else if (!pair.isEmpty()) {
                    params.put(pair, "");
                }
            }
        }

        return params;
    }

    /**
     * Reads the request body as a UTF-8 string.
     * Intended for POST/PUT handlers that need to parse a JSON body.
     */
    protected String readRequestBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    // -------------------------------------------------------------------------
    // Private response helpers
    // -------------------------------------------------------------------------

    private void sendResponse(HttpExchange exchange, int statusCode, String json, String requestId)
            throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("X-Amzn-RequestId", requestId);
        exchange.sendResponseHeaders(statusCode, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }

    private void sendError(HttpExchange exchange, int statusCode, String code, String message,
            String requestId) throws IOException {
        Map<String, Object> errorMap = new ApiError(code, message, requestId).toMap();
        String json = serializer.serialize(errorMap);
        sendResponse(exchange, statusCode, json, requestId);
    }
}
